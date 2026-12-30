package com.example.comments

import com.example.data.PreferencesManager
import com.example.source.ComicChapter
import com.example.source.ComicSource
import com.example.source.DownloadInfo
import com.example.source.LoginCredential
import com.example.source.SearchBook
import com.example.source.SourceCapabilities
import com.example.source.SourceException
import com.example.source.SourceManager
import com.example.source.SourceResult
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.MockResponse
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File
import java.util.concurrent.atomic.AtomicInteger

@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [34])
class NovelCommentRepositoryTest {
    @get:Rule val directory = TemporaryFolder()
    private val provider = TestProvider()
    private val native = TestNative()
    private var enabled = true
    private var autoMatch = false
    private var clock = 100L

    @Test fun listsTwelvePublicCommentProviders() {
        val repo = NovelCommentRepository.create(RuntimeEnvironment.getApplication(), SourceManager())
        assertEquals(listOf("weread", "douban", "qidian", "jjwxc", "zongheng", "17k", "wenku8", "ihuaben",
            "bangumi", "tencentcomic", "anilist", "kitsu"),
            repo.providerDescriptors.map { it.id })
        assertEquals(listOf("微信读书", "豆瓣读书", "起点", "晋江文学城", "纵横中文网", "17K小说网", "轻小说文库", "话本小说",
            "Bangumi", "腾讯动漫", "AniList", "Kitsu"),
            repo.providerDescriptors.map { it.name })
        assertEquals(setOf("bangumi", "douban", "tencentcomic", "anilist", "kitsu"),
            NovelCommentRepository.COMIC_AUTO_MATCH_PROVIDERS)
    }

    @Test fun numericNativeBookIdsSkipSearchAndEmptyOrFailedSourcesFallBack() = runBlocking {
        val directSources = listOf(TestProvider("ihuaben", supportsAutoMatch = false),
            TestProvider("wenku8", supportsAutoMatch = false))
        val repo = repository(directSources + provider)
        val editions = listOf("ihuaben", "wenku8_library")
        for ((index, source) in directSources.withIndex()) {
            val bookId = "${100 + index}"
            val nativeId = editions[index]
            val bundle = repo.loadChapterSummary("book-$index", "测试书", "作者", 0, "第一章 雨", emptyList(),
                nativeId, bookId)
            assertEquals(source.id, bundle.summary?.providerId)
            assertEquals(bookId, bundle.summary?.remoteBookId)
            assertEquals(0, source.searches)
            assertNull(repo.resolveBinding("invalid-$index", "测试书", "作者", nativeId, "abc"))
        }

        autoMatch = true
        directSources[0].empty = true
        directSources[1].fail = true
        for ((index, nativeId) in editions.withIndex()) {
            val bundle = repo.loadChapterSummary("fallback-$index", "测试书", "作者", 0, "第一章 雨", emptyList(),
                nativeId, "${200 + index}")
            assertEquals("p", bundle.summary?.providerId)
        }
    }

    @Test fun quickSwitchSavesConfidentAndAuthorlessMatchesAndPreservesBindingOnMiss() = runBlocking {
        val bangumi = TestProvider("bangumi", remoteAuthor = "")
        val repo = repository(listOf(provider, bangumi))
        val first = repo.quickSwitchProvider("local", "测试书", "作者", "p").commentValue()
        assertEquals("remote-book", first?.remoteBookId)
        assertTrue(first?.manual == true)
        assertEquals(first, repo.resolveBinding("local", "测试书", "作者", native.id, "native-book"))
        val next = repo.quickSwitchProvider("local", "《测试书》", "作者", "bangumi").commentValue()
        assertEquals("bangumi", next?.providerId)
        assertNull(repo.quickSwitchProvider("local", "无关标题", "作者", "p").commentValue())
        assertEquals(next, repo.resolveBinding("local", "测试书", "作者", native.id, "native-book"))
    }

    @Test fun comicNativeSummaryTakesPriorityAndSupportsWorksWithoutAnEpisodeId() = runBlocking {
        autoMatch = true
        val comic = TestNative("js_copy_manga").apply {
            summary = { book, chapter ->
                SourceResult.Success(ChapterCommentSummary(id, name, book, chapter, bookReviewCount = 7))
            }
        }
        val bangumi = TestProvider("bangumi")
        val repo = repository(listOf(bangumi), directSource = comic)
        val binding = repo.resolveBinding("comic", "测试书", "作者", comic.id, "comic-book", isComic = true)
        assertEquals(comic.id, binding?.providerId)
        val bundle = repo.loadChapterSummary("comic", "测试书", "作者", 0, "第一章 雨", emptyList(),
            comic.id, "comic-book", isComic = true)
        assertTrue(bundle.isNativeSource)
        assertEquals("", bundle.summary?.remoteChapterId)
        assertEquals(7, bundle.bookReviewCount)
        assertEquals(0, bangumi.searches)
    }

    @Test fun supportedComicNativeStaysSelectedAcrossEmptyAndFailedResponses() = runBlocking {
        autoMatch = true
        val comic = TestNative("pixiv").apply {
            summary = { book, chapter -> SourceResult.Success(ChapterCommentSummary(id, name, book, chapter)) }
        }
        val qidian = TestProvider("qidian")
        val bangumi = TestProvider("bangumi", remoteAuthor = "")
        val repo = repository(listOf(qidian, bangumi), directSource = comic)
        suspend fun load(force: Boolean = false) = repo.loadChapterSummary(
            "comic", "测试书", "", 0, "第一章 雨", emptyList(), comic.id, "artwork", "episode",
            forceRefresh = force, isComic = true,
        )
        assertEquals(comic.id, load().summary?.providerId)
        comic.summary = { _, _ -> SourceResult.Error(SourceException.NetworkError("fixture unavailable")) }
        assertEquals(comic.id, load(force = true).binding?.providerId)
        assertEquals(0, bangumi.searches)
        comic.summary = { book, chapter ->
            SourceResult.Success(ChapterCommentSummary(comic.id, comic.name, book, chapter, chapterCommentCount = 2))
        }
        val recovered = load(force = true)
        assertTrue(recovered.isNativeSource)
        assertEquals("episode", recovered.summary?.remoteChapterId)
        assertEquals(2, recovered.chapterCommentCount)
        assertEquals(0, qidian.searches)
    }

    @Test fun comicBindingIgnoresLegacyDiscoveryAndRoutesOnlyTheSelectedSource() = runBlocking {
        val store = CommentBindingStore(directory.root.resolve("bindings"))
        val bangumi = TestProvider("bangumi")
        val other = TestProvider("douban")
        val repo = NovelCommentRepository(store, CommentCacheStore(directory.root.resolve("cache")),
            listOf(bangumi, other, TestProvider("qidian")), { native.takeIf { source -> source.id == it } },
            autoMatch = { true }, aggregateEnabled = { true })
        assertTrue(repo.hasNativeCommentSupport(native.id))
        assertFalse(repo.hasNativeCommentSupport(null))
        assertFalse(repo.hasNativeCommentSupport(" "))
        assertFalse(repo.hasNativeCommentSupport("unsupported"))
        assertEquals(listOf("douban", "qidian"), repo.novelProviderDescriptors().map { it.id })
        assertEquals(listOf("bangumi", "douban"), repo.comicProviderDescriptors().map { it.id })
        val saved = binding().copy(providerId = "bangumi")
        val legacy = CommentBindingSet(localBookKey = "local", activeProviderId = "bangumi",
            sources = listOf(saved, saved.copy(providerId = "douban")), excludedProviderIds = setOf("kitsu"),
            discoveredAt = 123)
        store.saveSet(legacy)
        val updates = mutableListOf<ChapterCommentUiBundle>()
        suspend fun load(id: String? = native.id) = repo.loadChapterSummary(
            "local", "测试书", "作者", 0, "第一章 雨", emptyList(), id, "native-book", "episode",
            isComic = true, onUpdate = { updates.add(it) })
        val direct = load()
        assertTrue(direct.isNativeSource)
        assertEquals("native comment", repo.loadChapterComments(direct).commentValue().items.single().content)
        assertEquals(0, bangumi.searches)
        store.saveSet(legacy.copy(sources = legacy.sources.map { it.copy(manual = true) }))
        assertEquals("bangumi", load().summary?.providerId)
        assertEquals(0, other.summaries)
        val selected = repo.bindSingleSource(saved.copy(providerId = "douban"))
        assertTrue(selected.manual)
        assertEquals(CommentBindingSet(localBookKey = "local", mode = CommentBindingMode.SINGLE,
            activeProviderId = "douban", sources = listOf(selected)), repo.getBindingSet("local"))
        val manual = load()
        assertEquals("douban", manual.summary?.providerId)
        assertEquals("书评", repo.loadBookReviews(manual).commentValue().items.single().content)
        assertEquals("回复", repo.loadCommentReplies(manual, "1", paragraphAnchorId = "anchor")
            .commentValue().items.single().content)
        repo.setBindingDisabled("local", true)
        assertTrue(load().binding?.disabled == true)
        repo.resetComicToNativeSource("local")
        assertNull(repo.getBindingSet("local"))
        assertTrue(load().isNativeSource)
        assertEquals("bangumi", load("unsupported").summary?.providerId)
        assertEquals("bangumi", load(null).summary?.providerId)
        assertNull(repo.getBindingSet("local"))
        assertTrue(updates.all { !it.isAggregated && it.bindingSet == null && it.sourceSummaries.isEmpty() })
    }

    @Test fun comicAutoMatchAndQuickSwitchSearchAniListWithTheCleanedTitle() = runBlocking {
        val title = "被追放的转生重骑士用游戏知识开无双"
        val keywords = mutableListOf<String>()
        val anilist = object : NovelCommentProvider by TestProvider("anilist") {
            override suspend fun searchBooks(keyword: String): SourceResult<List<CommentRemoteBook>> {
                keywords += keyword
                return SourceResult.Success(listOf(CommentRemoteBook(id, name, "123", title)))
            }
        }
        autoMatch = true
        assertTrue("anilist" in NovelCommentRepository.COMIC_AUTO_MATCH_PROVIDERS)
        val auto = repository(listOf(anilist))
        assertEquals("anilist", auto.resolveBinding("auto", "$title 連載中", "", null, null, isComic = true)?.providerId)
        val manual = repository(listOf(anilist))
        val switched = manual.quickSwitchProvider("switch", "$title【漫画】 連載中", "", "anilist", isComic = true)
        assertEquals("123", switched.commentValue()?.remoteBookId)
        assertEquals(listOf(title, title), keywords)
    }

    @Test fun comicAutoMatchAndQuickSwitchUseEnabledComicProvidersAndKeepFullSearch() = runBlocking {
        autoMatch = true
        val qidian = TestProvider("qidian")
        val weread = TestProvider("weread")
        val bangumi = TestProvider("bangumi")
        val douban = TestProvider("douban")
        val repo = repository(listOf(qidian, weread, bangumi, douban), providerEnabled = { it != "bangumi" })
        assertEquals(listOf("bangumi", "douban", "qidian", "weread"), repo.providerDescriptors(isComic = true).map { it.id })
        assertEquals("douban", repo.resolveBinding("local-comic", "测试书", "作者", null, null, isComic = true)?.providerId)
        val unsupported = repo.loadChapterSummary("comic", "测试书", "作者", 0, "第一章 雨", emptyList(),
            "biquge_co", "comic-book", "episode", isComic = true)
        assertEquals("douban", unsupported.summary?.providerId)
        assertNull(repo.quickSwitchProvider("comic", "测试书", "作者", "qidian", isComic = true).commentValue())
        assertEquals("douban", repo.quickSwitchProvider("comic", "测试书", "作者", "douban", isComic = true).commentValue()?.providerId)
        assertEquals(0, qidian.searches)
        assertEquals(0, weread.searches)
        assertEquals(0, bangumi.searches)
        assertEquals("qidian", repo.searchRemoteBooks("qidian", "测试书").commentValue().single().providerId)
    }

    @Test fun autoMatchCancelsASlowSearchAndRetainsFastResults() = runBlocking {
        val cancelled = CompletableDeferred<Unit>()
        val attempts = AtomicInteger()
        val slow = object : NovelCommentProvider {
            override val id = "weread"
            override val name = "微信读书"
            override val supportsAutoMatch = true
            override suspend fun getChapters(bookId: String) = SourceResult.Success(emptyList<CommentRemoteChapter>())
            override suspend fun searchBooks(keyword: String): SourceResult<List<CommentRemoteBook>> {
                if (attempts.incrementAndGet() == 1) {
                    try {
                        awaitCancellation()
                    } finally {
                        cancelled.complete(Unit)
                    }
                }
                return SourceResult.Success(listOf(CommentRemoteBook(id, name, "slow", keyword, "作者")))
            }
        }
        val repo = NovelCommentRepository(
            CommentBindingStore(directory.root.resolve("timeout-bindings.json")),
            CommentCacheStore(directory.root.resolve("timeout-cache.json")),
            listOf(slow, provider), autoMatch = { true },
        )
        val binding = withTimeout(10_000) { repo.resolveBinding("local", "测试书", "作者", null, null) }
        assertEquals("p", binding?.providerId)
        assertTrue(cancelled.isCompleted)
        assertEquals(1, provider.searches)
        assertEquals("slow", repo.searchRemoteBooks("weread", "测试书").commentValue().single().bookId)
    }

    @Test fun nativeHasPriorityAndConcurrentRequestsReuseCachedSummaryAndPage() = runBlocking {
        autoMatch = true
        val repo = repository()
        val bundles = List(4) { async { loadNative(repo) } }.awaitAll()
        val bundle = bundles.first()
        assertEquals(1, native.summaries)
        assertEquals(0, provider.searches)
        assertTrue(bundle.isNativeSource)
        assertEquals("native", bundle.summary?.providerId)
        assertEquals(2, bundle.paragraphs.getValue(0).totalCount)
        assertEquals(9, bundle.chapterCommentCount)
        assertEquals("native comment", repo.loadParagraphComments(bundle, 0).commentValue().items.single().content)
        repo.loadParagraphComments(bundle, 0)
        assertEquals(1, native.pages)
        assertEquals("native comment", repo.loadChapterComments(requireNotNull(bundle.summary)).commentValue().items.single().content)
        assertEquals(2, native.pages)
        assertEquals("native", loadNative(repository()).summary?.providerId)
        assertEquals(1, native.summaries)
    }

    @Test fun manualBindingOverridesNativeAndUsesRemoteChapterAndParagraphIds() = runBlocking {
        val repo = repository()
        repo.saveBinding(binding())
        repo.updateChapterOffset("local", 1)
        val bundle = loadNative(repo, title = "未命名")
        assertEquals("p", bundle.summary?.providerId)
        assertEquals("remote-two", bundle.summary?.remoteChapterId)
        assertFalse(bundle.isNativeSource)
        assertEquals(5, bundle.paragraphs.getValue(1).totalCount)
        assertEquals(0, native.summaries)
        val page = repo.loadParagraphComments(bundle, 1).commentValue()
        assertEquals("remote comment", page.items.single().content)
        assertEquals(0, provider.lastParagraph)
        assertEquals("anchor", provider.lastAnchor)
        assertEquals("书评", repo.loadBookReviews(checkNotNull(bundle.summary)).commentValue().items.single().content)
        repo.clearBinding("local")
        assertTrue(loadNative(repo).isNativeSource)
    }

    @Test fun emptyFanqieSummaryFallsBackAndPersistsCrossSourceBinding() = runBlocking {
        autoMatch = true
        val fanqie = TestNative("fanqie").apply {
            summary = { book, chapter -> SourceResult.Success(ChapterCommentSummary(id, name, book, chapter)) }
        }
        val repo = repository(directSource = fanqie)
        val bundle = loadNative(repo, nativeId = fanqie.id)
        assertFalse(bundle.isNativeSource)
        assertEquals("remote-one", bundle.summary?.remoteChapterId)
        assertEquals("p", bundle.binding?.providerId)
        assertEquals(bundle.binding, repo.resolveBinding("local", "测试书", "作者", fanqie.id, "native-book"))
        assertEquals(bundle, loadNative(repo, nativeId = fanqie.id))
        assertEquals(1, fanqie.summaries)
        assertEquals(1, provider.searches)
    }

    @Test fun sfacgGuestErrorFallsBackOnlyWithAutoMatchEnabled() = runBlocking {
        val sfacg = TestNative("sfacg").apply {
            summary = { _, _ -> SourceResult.Error(SourceException.NetworkError("访客评论不可用")) }
        }
        val repo = repository(directSource = sfacg)
        val native = loadNative(repo, nativeId = sfacg.id)
        assertTrue(native.isNativeSource)
        assertEquals("访客评论不可用", native.notice)
        assertEquals(0, provider.searches)

        autoMatch = true
        val fallback = loadNative(repo, nativeId = sfacg.id)
        assertFalse(fallback.isNativeSource)
        assertEquals("p", fallback.summary?.providerId)
        assertEquals(1, sfacg.summaries)
        assertEquals(1, provider.searches)
    }

    @Test fun manualNativeBindingAndExplicitUnbindSuppressFallback() = runBlocking {
        autoMatch = true
        val fanqie = TestNative("fanqie").apply {
            summary = { book, chapter -> SourceResult.Success(ChapterCommentSummary(id, name, book, chapter)) }
        }
        val repo = repository(directSource = fanqie)
        repo.saveBinding(CommentSourceBinding("local", fanqie.id, fanqie.name, "native-book", "测试书", "作者"))
        val bound = loadNative(repo, nativeId = fanqie.id)
        assertTrue(bound.isNativeSource)
        assertEquals(fanqie.id, bound.binding?.providerId)
        assertEquals(0, bound.chapterCommentCount)
        repo.clearBinding("local", keepUnmatched = true)
        assertNull(loadNative(repo, nativeId = fanqie.id).summary)
        assertEquals(0, provider.searches)
    }

    @Test fun anyNativeCommentChannelKeepsNativeSummary() = runBlocking {
        autoMatch = true
        val fanqie = TestNative("fanqie")
        val repo = repository(directSource = fanqie)
        val base = ChapterCommentSummary(fanqie.id, fanqie.name, "native-book", "native-chapter")
        val summaries = listOf(
            base.copy(chapterCommentCount = 1),
            base.copy(paragraphSummaries = listOf(ParagraphCommentSummary(0, null, 1))),
            base.copy(highlights = listOf(NovelCommentItem("1", "", content = "划线", providerId = fanqie.id))),
            base.copy(bookReviewCount = 1),
        )
        for (summary in summaries) {
            fanqie.summary = { _, _ -> SourceResult.Success(summary) }
            assertEquals(summary, loadNative(repo, nativeId = fanqie.id, refresh = true).summary)
        }
        assertEquals(0, provider.searches)
    }

    @Test fun disabledBookAndGlobalPreferencePreventFetches() = runBlocking {
        val repo = repository()
        repo.setBindingDisabled("local", true)
        assertTrue(loadNative(repo).binding?.disabled == true)
        assertEquals(0, native.summaries)
        repo.setBindingDisabled("local", false)
        repo.saveBinding(binding())
        enabled = false
        assertNull(loadNative(repo).summary)
        assertEquals(0, provider.catalogues)
        enabled = true
        repo.setBindingDisabled("local", true)
        assertNull(loadNative(repo).summary)
        assertEquals(0, provider.summaries)
    }

    @Test fun localAutoMatchRequiresOptInAndPersistsHighConfidenceBinding() = runBlocking {
        val repo = repository()
        assertNull(repo.resolveBinding("local", "测试书", "作者", null, null))
        assertEquals(0, provider.searches)
        assertNull(repo.resolveBinding("online:biquge_co:book", "测试书", "作者", "biquge_co", "book"))
        assertEquals(0, provider.searches)
        assertEquals("remote-book", repo.searchRemoteBooks("p", "测试书").commentValue().single().bookId)
        assertEquals(1, provider.searches)
        autoMatch = true
        assertEquals("remote-book", repo.resolveBinding("local", "测试书", "作者", null, null)?.remoteBookId)
        assertEquals(1, provider.searches)
        autoMatch = false
        assertEquals("p", repo.resolveBinding("local", "测试书", "作者", null, null)?.providerId)
        repo.clearBinding("local", keepUnmatched = true)
        autoMatch = true
        assertNull(repo.resolveBinding("local", "测试书", "作者", "native", "native-book"))
        assertEquals("p", repo.resolveBinding("online:biquge_co:book", "测试书", "作者", "biquge_co", "book")?.providerId)
        assertEquals(1, provider.searches)
    }

    @Test fun onlineSourceWithoutNativeCommentsWaitsForParallelSearchesAndKeepsBestBinding() = runBlocking {
        val bestStarted = CompletableDeferred<Unit>()
        val weakerStarted = CompletableDeferred<Unit>()
        val best = object : NovelCommentProvider by provider {
            override val id = "best"
            override suspend fun searchBooks(keyword: String): SourceResult<List<CommentRemoteBook>> {
                bestStarted.complete(Unit)
                weakerStarted.await()
                return provider.searchBooks(keyword).map { results -> results.map { it.copy(providerId = id) } }
            }
        }
        val weaker = object : NovelCommentProvider by provider {
            override val id = "weaker"
            override suspend fun searchBooks(keyword: String): SourceResult<List<CommentRemoteBook>> {
                weakerStarted.complete(Unit)
                bestStarted.await()
                return SourceResult.Success(listOf(CommentRemoteBook(id, name, "other", keyword, "不同署名")))
            }
        }
        val failed = object : NovelCommentProvider by provider {
            override val id = "failed"
            override suspend fun searchBooks(keyword: String): SourceResult<List<CommentRemoteBook>> =
                throw SourceException.NetworkError("站点暂不可用")
        }
        autoMatch = true
        val repo = repository(listOf(weaker, failed, best))
        val bundle = withTimeout(5_000) {
            repo.loadChapterSummary(
                "online:biquge_co:book", "测试书", "作者", 0, "第一章 雨",
                listOf("正文"), "biquge_co", "book", "biquge-chapter",
            )
        }
        assertFalse(bundle.isNativeSource)
        assertEquals("best", bundle.binding?.providerId)
        assertEquals("remote-one", bundle.summary?.remoteChapterId)
        assertEquals("best", repo.resolveBinding("online:biquge_co:book", "测试书", "作者", "biquge_co", "book")?.providerId)
        assertEquals(1, provider.searches)
    }

    @Test fun repliesUseTheRemoteBookChapterAndParagraphAnchor() = runBlocking {
        val repo = repository()
        repo.saveBinding(binding())
        val bundle = loadNative(repo)
        val item = repo.loadParagraphComments(bundle, 1).commentValue().items.single()
        assertEquals("anchor", item.paragraphAnchorId)
        val first = repo.loadCommentReplies(bundle, item.id, paragraphAnchorId = item.paragraphAnchorId).commentValue()
        assertEquals("next", first.nextCursor)
        assertEquals("回复", first.items.single().content)
        val next = repo.loadCommentReplies(bundle, item.id, first.nextCursor, item.paragraphAnchorId).commentValue()
        assertNull(next.nextCursor)
        repo.setBindingDisabled("local", true)
        assertTrue(repo.loadCommentReplies(bundle, item.id).commentValue().items.isEmpty())
    }

    @Test fun fetchErrorsDegradeAndRefreshCanRecoverWithoutSwallowingCancellation() = runBlocking {
        val repo = repository()
        repo.saveBinding(binding())
        provider.fail = true
        val error = loadNative(repo)
        assertNull(error.summary)
        assertTrue(error.notice.orEmpty().contains("稍后"))
        loadNative(repo)
        assertEquals(1, provider.summaries)
        provider.fail = false
        assertNotNull(loadNative(repo, refresh = true).summary)
        assertEquals(2, provider.catalogues)
        provider.fail = true
        val stale = loadNative(repo, refresh = true)
        assertNotNull(stale.summary)
        assertTrue(stale.notice.orEmpty().contains("稍后"))
        assertEquals(3, provider.summaries)
        clock += 16_000
        provider.cancel = true
        val cancelled = runCatching { loadNative(repo, refresh = true) }.exceptionOrNull()
        assertTrue(cancelled is CancellationException)
        provider.cancel = false
        provider.fail = false
        assertNotNull(loadNative(repo, refresh = true).summary)
    }

    @Test fun forceRefreshRetriesAFailedCatalogueImmediately() = runBlocking {
        val repo = repository()
        repo.saveBinding(binding())
        provider.catalogueFails = true
        assertNull(loadNative(repo).summary)
        provider.catalogueFails = false
        assertNull(loadNative(repo).summary)
        assertEquals(1, provider.catalogues)
        assertNotNull(loadNative(repo, refresh = true).summary)
        assertEquals(2, provider.catalogues)
    }

    @Test fun publicWeReadMatchesWithoutKeyAndFallsBackToTheBookAnchor() = runBlocking {
        MockWebServer().use { server ->
            autoMatch = true
            val weread = WeReadCommentProvider({ null }, OkHttpClient(), server.url("/gateway"), server.url("/"), 0) { clock }
            val repo = repository(listOf(weread))
            server.enqueue(MockResponse().setBody(publicWeReadSearch))
            server.enqueue(MockResponse().setBody(publicWeReadChapters))
            server.enqueue(MockResponse().setBody(publicWeReadBookmarks.replace("深夜下起了雨", "深夜下起了雨，窗边亮起了灯")))
            server.enqueue(MockResponse().setBody(publicWeReadDetail))
            val bundle = repo.loadChapterSummary("local", "长夜", "作者", 84, "第八十五章 新章", listOf("深夜下起了雨，窗边亮起了灯。"))
            assertEquals("weread", bundle.binding?.providerId)
            assertEquals("b123|publicToken", bundle.binding?.remoteBookId)
            assertEquals("public", bundle.summary?.remoteChapterId)
            assertEquals(52, bundle.paragraphs.getValue(0).totalCount)
            assertEquals("长评", repo.loadBookReviews(bundle).commentValue().items.single().content)
            assertEquals("12", repo.loadChapterSummary("local", "长夜", "作者", 2, "第一章 雨", emptyList())
                .summary?.remoteChapterId)
            assertEquals(4, server.requestCount)
        }
    }

    @Test fun providerPreferencesGateSearchAutoMatchExistingBindingsAndNativeFetches() = runBlocking {
        val prefs = PreferencesManager(RuntimeEnvironment.getApplication())
        val repo = repository(providerEnabled = prefs::isCommentProviderEnabled)
        autoMatch = true
        assertTrue(repo.isProviderEnabled("p"))
        val first = repo.loadChapterSummary("local", "测试书", "作者", 0, "第一章 雨", emptyList())
        assertEquals("p", first.summary?.providerId)
        val revision = repo.providerRevisions.value["p"] ?: 0L

        prefs.setCommentProviderEnabled("p", false)
        repo.onProviderToggled("p")
        assertFalse(PreferencesManager(RuntimeEnvironment.getApplication()).isCommentProviderEnabled("p"))
        assertEquals(revision + 1, repo.providerRevisions.value["p"])
        assertNull(repo.resolveBinding("another-book", "测试书", "作者", null, null))
        val disabled = loadNative(repo)
        assertNull(disabled.summary)
        assertEquals("p", disabled.binding?.providerId)
        assertEquals("该评论源已在设置中关闭", disabled.notice)
        val search = repo.searchRemoteBooks("p", "测试书") as SourceResult.Error
        assertEquals(disabled.notice, search.exception.message)
        assertTrue(repo.loadBookReviews(first) is SourceResult.Error)
        assertEquals(1, provider.searches)
        assertEquals(1, provider.summaries)
        assertEquals(1, provider.catalogues)

        prefs.setCommentProviderEnabled("native", false)
        repo.onProviderToggled("native")
        val nativeDisabled = repo.loadChapterSummary("native-only", "测试书", "作者", 0, "第一章 雨", emptyList(),
            "native", "native-book", "native-chapter")
        assertEquals(disabled.notice, nativeDisabled.notice)
        assertEquals(0, native.summaries)

        prefs.setCommentProviderEnabled("p", true)
        repo.onProviderToggled("p")
        assertEquals(setOf("native"), prefs.disabledCommentProviders)
        assertEquals("p", repo.resolveBinding("another-book", "测试书", "作者", null, null)?.providerId)
        assertEquals("p", loadNative(repo).summary?.providerId)
        assertEquals(2, provider.searches)
        assertEquals(2, provider.summaries)
    }

    @Test fun firstLocalChapterUsesQidianParagraphsWhenTheImportedAuthorIsUnknown() = runBlocking {
        autoMatch = true
        val title = "诡秘之主"
        val qidian = TestProvider("qidian", remoteAuthor = "爱潜水的乌贼", remoteTitle = title)
        val bangumi = TestProvider("bangumi", remoteAuthor = "", remoteTitle = title)
        val repo = repository(listOf(bangumi, qidian))

        val chapter = repo.loadChapterSummary("local-guimi", "$title.txt", "未知作者", 0, "第一章 雨", listOf("正文"))
        assertEquals(qidian.id, chapter.binding?.providerId)
        assertEquals(5, chapter.paragraphs.getValue(0).totalCount)
        assertEquals(qidian.id, repo.resolveBinding("local-guimi", title, "未知作者", null, null)?.providerId)
        assertEquals(0, bangumi.summaries)
    }

    @Test fun exactTitleFallbackUsesNovelAndComicProviderOrders() = runBlocking {
        autoMatch = true
        val providers = listOf("douban", "tencentcomic", "bangumi", "qidian").map {
            TestProvider(it, remoteAuthor = "不详")
        }
        val repo = repository(providers)

        assertEquals("qidian", repo.resolveBinding("novel", "测试书", "作者", null, null)?.providerId)
        assertEquals("bangumi", repo.resolveBinding("comic", "测试书", "作者", null, null, isComic = true)?.providerId)
        assertEquals("bangumi", repo.resolveBinding("comic-no-author", "测试书", "未知作者", null, null, isComic = true)?.providerId)

        val noBangumi = repository(providers, providerEnabled = { it != "bangumi" })
        assertEquals("tencentcomic", noBangumi.resolveBinding("comic-without-bangumi", "测试书", "作者", null, null,
            isComic = true)?.providerId)
    }

    @Test fun unknownAuthorCollisionDoesNotFallBackToBookReviews() = runBlocking {
        autoMatch = true
        val weread = object : NovelCommentProvider by TestProvider("weread") {
            override suspend fun searchBooks(keyword: String) = SourceResult.Success(listOf(
                CommentRemoteBook(id, name, "one", keyword, "作者甲"),
                CommentRemoteBook(id, name, "two", keyword, "作者乙"),
            ))
        }
        val repo = repository(listOf(TestProvider("bangumi", remoteAuthor = ""), weread))
        assertNull(repo.resolveBinding("novel", "测试书", "未知作者", null, null))
    }

    @Test fun firstBangumiExactTitleMatchesWithoutRemoteAuthorAndUsesSingleBookAnchor() = runBlocking {
        MockWebServer().use { server ->
            autoMatch = true
            val bangumi = BangumiCommentProvider(OkHttpClient(), server.url("/"), server.url("/"), 0) { clock }
            val repo = repository(listOf(bangumi))
            server.enqueue(MockResponse().setBody("""{"list":[
                {"id":360810,"name_cn":"三体","collection":{"collect":7}},
                {"id":9585,"name_cn":"三体全集（全三册）","collection":{"collect":1200}}
            ]}"""))
            server.enqueue(MockResponse().setBody("""{"total":1,"data":[{"id":21,"comment":"短评","rate":9}]}"""))
            val chapter = repo.loadChapterSummary("local", "三体", "刘慈欣", 27, "第二十八章", emptyList())
            assertEquals("bangumi", chapter.binding?.providerId)
            assertEquals("9585", chapter.summary?.remoteChapterId)
            assertEquals(1, chapter.bookReviewCount)
            server.takeRequest(3, java.util.concurrent.TimeUnit.SECONDS)
            assertEquals("/p1/subjects/9585/comments", server.takeRequest(3, java.util.concurrent.TimeUnit.SECONDS)?.requestUrl?.encodedPath)
        }
    }

    @Test fun invalidationRefreshesWeReadSearchCatalogueSummaryPagesFailuresAndReviewCounts() = runBlocking {
        MockWebServer().use { server ->
            var apiKey = "wrk-old"
            val weread = WeReadCommentProvider({ apiKey }, OkHttpClient(), server.url("/"), minimumIntervalMs = 0) { clock }
            val repo = repository(listOf(weread, provider))
            repo.saveBinding(binding().copy(providerId = "weread"))
            fun response(body: String) = server.enqueue(MockResponse().setBody(body))
            fun summaryResponses(uid: Int, count: Int) {
                response("""{"chapters":[{"chapterUid":$uid,"title":"第一章 雨"}]}""")
                response("""{"items":[]}""")
                response("""{"reviews":[],"reviewsCnt":$count}""")
            }
            response("""{"results":[]}""")
            repo.searchRemoteBooks("weread", "测试书").commentValue()
            repo.searchRemoteBooks("p", "测试书").commentValue()
            summaryResponses(12, 3)
            val old = loadNative(repo)
            assertEquals(3, old.bookReviewCount)
            response("""{"reviews":[],"reviewsCnt":3}""")
            assertEquals(3, repo.loadBookReviews(old).commentValue().totalCount)
            server.enqueue(MockResponse().setResponseCode(403))
            assertTrue(repo.loadBookReviews(old, "20:0") is SourceResult.Error)
            assertEquals(6, server.requestCount)

            apiKey = "wrk-new"
            repo.invalidateProviderCache("weread")
            repo.searchRemoteBooks("p", "测试书").commentValue()
            assertEquals(1, provider.searches)
            response("""{"results":[]}""")
            repo.searchRemoteBooks("weread", "测试书").commentValue()
            summaryResponses(12, 9)
            val fresh = loadNative(repo)
            assertEquals(9, fresh.bookReviewCount)
            response("""{"reviews":[],"reviewsCnt":9}""")
            assertEquals(9, repo.loadBookReviews(fresh).commentValue().totalCount)
            response("""{"reviews":[],"reviewsCnt":9}""")
            assertEquals(9, repo.loadBookReviews(fresh, "20:0").commentValue().totalCount)
            repeat(6) { server.takeRequest() }
            repeat(6) { assertEquals("Bearer wrk-new", server.takeRequest().getHeader("Authorization")) }
        }
    }

    @Test fun paragraphKeepsSubstringRangeAndLocalTextMatchesAndAssignsAmbiguityOnce() = runBlocking {
        val quote = "深夜下起了雨"
        val anchor = ParagraphCommentSummary(null, quote, 52, "b123_12_100-120",
            pillKind = PillKind.HIGHLIGHT, quoteRange = "100-120", chapterUid = 12)
        fun thought(id: String, text: String?, range: String? = null, uid: Int = 12) =
            NovelCommentItem(id, "读者", content = id, providerId = "weread", quoteText = text,
                quoteRange = range, chapterUid = uid)
        val summary = ChapterCommentSummary("weread", "微信读书", "b123", "12", quotedComments = listOf(
            thought("substring", "窗外深夜下起了雨"),
            thought("overlap", null, "103-114"),
            thought("local-text", "窗边亮起了一盏灯"),
            thought("foreign", null, "103-114", 99),
            thought("unmatched", "月亮在沙丘上升起来"),
            thought("best-only", "寂静的长街上响起了钟声"),
            thought("tie", "独一无二的引用"),
        ))
        val competing = ParagraphCommentSummary(null, "寂静的长街上响起了钟声", 1, "different")
        val candidate = ParagraphCommentSummary(null, "寂静的长街上响起了钟声之前", 1, "longer")
        val tied = ParagraphCommentSummary(null, "独一无二的引用", 1, "tied")
        val bundle = ChapterCommentUiBundle(summary, mapOf(
            1 to ResolvedParagraphComments(1, 1, listOf(competing, tied)),
            0 to ResolvedParagraphComments(0, 52, listOf(anchor, candidate, tied),
                localParagraphText = "深夜下起了雨。窗边亮起了一盏灯。"),
        ))
        val repo = repository()
        assertEquals(listOf("substring", "overlap", "local-text", "tie"),
            repo.loadParagraphComments(bundle, 0).commentValue().items.map { it.id })
        assertEquals(listOf("best-only"), repo.loadParagraphComments(bundle, 1).commentValue().items.map { it.id })
    }

    @Test fun emptyFilteredBatchCanContinueToALaterParagraphMatch() = runBlocking {
        MockWebServer().use { server ->
            val provider = WeReadCommentProvider({ null }, OkHttpClient(), server.url("/gateway"), server.url("/"), 0,
                readCookies = { "wr_vid=7; wr_skey=session" }, clock = { clock += 3000L; clock })
            val repo = repository(listOf(provider))
            val anchor = ParagraphCommentSummary(null, "深夜下起了雨", 52, "b123_12_10-20", pillKind = PillKind.HIGHLIGHT)
            val summary = ChapterCommentSummary("weread", "微信读书", "b123", "12")
            val bundle = ChapterCommentUiBundle(summary, mapOf(0 to ResolvedParagraphComments(0, 52, listOf(anchor))))
            server.enqueue(MockResponse().setBody("""{"reviews":[{"reviewId":"x","content":"别段","abstract":"天空挂着弯月"}],
                "hasMore":true,"maxIdx":77,"synckey":123}"""))
            server.enqueue(MockResponse().setBody("""{"reviews":[{"reviewId":"y","content":"本段","abstract":"深夜下起了雨"}]}"""))
            val first = repo.loadParagraphComments(bundle, 0).commentValue()
            assertTrue(first.items.isEmpty())
            assertTrue(first.hasMore)
            val second = repo.loadParagraphComments(bundle, 0, first.nextCursor).commentValue()
            assertEquals("y", second.items.single().id)
            assertFalse(second.hasMore)
            server.takeRequest()
            val url = requireNotNull(server.takeRequest().requestUrl)
            assertEquals("77", url.queryParameter("maxIdx"))
            assertEquals("123", url.queryParameter("synckey"))
        }
    }

    @Test fun aggregateWeReadKeepsDifferentParagraphsAndChapterSeparate() = runBlocking {
        MockWebServer().use { server ->
            val provider = WeReadCommentProvider({ null }, OkHttpClient(), server.url("/gateway"), server.url("/"), 0,
                readCookies = { "wr_vid=7; wr_skey=session" }, clock = { clock })
            val repo = repository(listOf(provider))
            val texts = listOf("窗外深夜下起了雨", "窗边亮起了一盏灯")
            val anchors = texts.mapIndexed { index, text ->
                ParagraphCommentSummary(null, text, 80000, "mark$index", pillKind = PillKind.HIGHLIGHT, chapterUid = 12)
            }
            val summary = ChapterCommentSummary("weread", "微信读书", "book", "12", paragraphSummaries = anchors)
            val partial = ChapterCommentUiBundle(summary, CommentMatcher.anchorParagraphs(texts, summary, false))
            val source = binding().copy(providerId = "weread", remoteBookId = "book")
            val set = CommentBindingSet(localBookKey = source.localBookKey, sources = listOf(source),
                activeProviderId = "weread", discoveredAt = 1)
            val bundle = CommentAggregator.merge(mapOf("weread" to partial), mapOf("weread" to ProviderStatus.OK),
                set, 1).copy(isAggregated = true)
            server.enqueue(MockResponse().setBody("""{"reviews":[
                {"reviewId":"a","content":"甲","abstract":"窗外深夜下起了雨"},
                {"reviewId":"b","content":"乙","abstract":"窗边亮起了一盏灯"},
                {"reviewId":"c","content":"全章想法"},
                {"reviewId":"d","content":"别章","chapterUid":99,"abstract":"窗边亮起了一盏灯"}]}"""))
            assertEquals("a", repo.loadParagraphComments(bundle, 0).commentValue().items.single().id)
            assertEquals("b", repo.loadParagraphComments(bundle, 1).commentValue().items.single().id)
            assertEquals(setOf("a", "b", "c"), repo.loadChapterComments(bundle).commentValue().items.map { it.id }.toSet())
            assertEquals(1, server.requestCount)
        }
    }

    @Test fun loggedInWeReadFetchesByBookmarkWhenTheParagraphHasNoStoredThoughts() = runBlocking {
        MockWebServer().use { server ->
            val provider = WeReadCommentProvider({ null }, OkHttpClient(), server.url("/gateway"), server.url("/"), 0,
                readCookies = { "wr_vid=7; wr_skey=session" }, clock = { clock })
            val repo = repository(listOf(provider))
            val summary = ChapterCommentSummary("weread", "微信读书", "b123", "public")
            val anchor = ParagraphCommentSummary(null, "深夜下起了雨", 52, "b123_12_10-20", pillKind = PillKind.HIGHLIGHT)
            val bundle = ChapterCommentUiBundle(summary, mapOf(0 to ResolvedParagraphComments(0, 52, listOf(anchor))))
            server.enqueue(MockResponse().setBody("""{"reviews":[{"reviewId":"match","content":"读后感","markText":"深夜下起了雨"},
                {"reviewId":"other","content":"别段","markText":"屋外已经看不见月亮"}]}"""))
            assertEquals("match", repo.loadParagraphComments(bundle, 0).commentValue().items.single().id)
            assertEquals("12", server.takeRequest().requestUrl?.queryParameter("chapterUid"))
        }
    }

    @Test fun guestWeReadAutoBindingUpgradesToQidianAndUndoRestoresItAsManual() = runBlocking {
        autoMatch = true
        val store = CommentBindingStore(directory.root.resolve("bindings.json")) { clock }
        val saved = binding().copy(providerId = "weread")
        store.save(saved)
        val qidian = TestProvider("qidian")
        val disabled = TestProvider("jjwxc")
        val weread = TestProvider("weread")
        val douban = TestProvider("douban")
        val repo = repository(listOf(qidian, disabled, weread, douban), providerEnabled = { it != disabled.id })
        val result = repo.loadChapterSummary("local", "测试书", "作者", 0, "第一章 雨", listOf("正文"))
        val upgraded = requireNotNull(result.binding)
        assertEquals("qidian", upgraded.providerId)
        assertEquals("qidian", result.summary?.providerId)
        assertFalse(upgraded.manual)
        assertEquals(upgraded, store.get("local"))
        assertEquals(listOf(1, 0, 0, 0), listOf(qidian, disabled, weread, douban).map { it.searches })
        val undo = requireNotNull(repo.takeAutoBindingUpgrade(upgraded))
        assertTrue(repo.undoAutoBindingUpgrade(undo))
        assertEquals(saved.copy(manual = true, updatedAtMs = clock), repo.resolveBinding("local", "测试书", "作者", null, null))
        assertNull(repo.takeAutoBindingUpgrade(upgraded))
    }

    @Test fun keepsUnmatchedPublishedAndManualWeReadBindingsWithoutRepeatedSearches() = runBlocking {
        autoMatch = true
        val store = CommentBindingStore(directory.root.resolve("bindings.json")) { clock }
        store.save(binding().copy(providerId = "weread"))
        val qidian = TestProvider("qidian", remoteTitle = "诡秘之主")
        val repo = repository(listOf(qidian))
        assertEquals("weread", repo.resolveBinding("local", "病隙碎笔", "史铁生", null, null)?.providerId)
        assertEquals(1, qidian.searches)
        clock += 6 * 60_000L
        assertEquals("weread", repo.resolveBinding("local", "病隙碎笔", "史铁生", null, null)?.providerId)
        assertEquals(1, qidian.searches)
        repo.saveBinding(binding().copy(providerId = "weread", localBookKey = "manual"))
        val manual = repo.resolveBinding("manual", "诡秘之主", "作者", null, null)
        assertEquals("weread", manual?.providerId)
        assertTrue(manual?.manual == true)
        assertEquals(1, qidian.searches)
        clock += 30 * 60_000L
        assertEquals("weread", repo.resolveBinding("local", "病隙碎笔", "史铁生", null, null)?.providerId)
        assertEquals(2, qidian.searches)
    }

    @Test fun loginChangesPriorityForNewBooksButKeepsTheWorkingQidianBinding() = runBlocking {
        autoMatch = true
        val credentials = mutableMapOf<String, String>()
        val secrets = CommentSecretStore(credentials::get, { k, v -> credentials[k] = v }, { credentials.remove(it) })
        val qidian = TestProvider("qidian")
        val weread = TestProvider("weread")
        val repo = repository(listOf(weread, qidian), secretStore = secrets)
        val guest = repo.resolveBinding("guest", "测试书", "作者", null, null)
        assertEquals("qidian", guest?.providerId)
        secrets.saveCookies("weread", "wr_vid=7; wr_skey=session")
        repo.invalidateProviderCache("weread")
        assertEquals(guest, repo.resolveBinding("guest", "测试书", "作者", null, null))
        assertEquals("weread", repo.resolveBinding("logged-in", "测试书", "作者", null, null)?.providerId)
    }

    @Test fun authChangeClearsWeReadThoughtsAndFailedSession() = runBlocking {
        MockWebServer().use { server ->
            var cookies = "wr_vid=7; wr_skey=old"
            val provider = WeReadCommentProvider({ null }, OkHttpClient(), server.url("/gateway"), server.url("/"), 0,
                readCookies = { cookies }, clock = { clock })
            val repo = repository(listOf(provider))
            server.enqueue(MockResponse().setBody("""{"reviews":[{"reviewId":"old","content":"以前"}]}"""))
            assertEquals("old", provider.getParagraphComments("b", "12", 0).commentValue().items.single().id)
            server.enqueue(MockResponse().setBody("""{"errCode":-2010}"""))
            assertTrue(provider.getParagraphComments("b", "13", 0) is SourceResult.Error)
            assertTrue(provider.sessionExpired.value)
            cookies = "wr_vid=7; wr_skey=new"
            repo.invalidateProviderCache("weread")
            assertFalse(provider.sessionExpired.value)
            assertEquals(1L, repo.providerRevisions.value.getValue("weread"))
            server.enqueue(MockResponse().setBody("""{"reviews":[{"reviewId":"new","content":"现在"}]}"""))
            assertEquals("new", provider.getParagraphComments("b", "12", 0).commentValue().items.single().id)
            val headers = List(3) { server.takeRequest().getHeader("Cookie") }
            assertEquals(listOf("wr_vid=7; wr_skey=old", "wr_vid=7; wr_skey=old", cookies), headers)
        }
    }

    @Test fun loggedInWeReadEditionMismatchFallsBackToPublicAndLoadsInferredChapters() = runBlocking {
        MockWebServer().use { server ->
            val credentials = mutableMapOf("comment_web_cookies_weread" to "wr_vid=7; wr_skey=session")
            val secrets = CommentSecretStore(credentials::get, { k, v -> credentials[k] = v }, { credentials.remove(it) })
            val weread = WeReadCommentProvider({ null }, OkHttpClient(), server.url("/gateway"), server.url("/"), 0,
                readCookies = { secrets.readCookies("weread") }, clock = { clock })
            val cache = CommentCacheStore(directory.root.resolve("edition-cache.json"), now = { clock })
            val repo = NovelCommentRepository(
                CommentBindingStore(directory.root.resolve("edition-bindings.json")) { clock },
                cache, listOf(weread), secretStore = secrets, now = { clock },
            )
            repo.saveBinding(CommentSourceBinding("local", "weread", "微信读书", "22737189", "病隙碎笔", "史铁生"))

            // 1. chapterInfos does not match "第一节" (none titled "第一节" or chapter 1)
            server.enqueue(MockResponse().setBody("""{"data":[{"updated":[
                {"chapterUid":1,"chapterIdx":1,"title":"封面"},
                {"chapterUid":503,"chapterIdx":4,"title":"一"},
                {"chapterUid":506,"chapterIdx":7,"title":"四"}
            ]}]}"""))
            // 2. webSummary for "public" -> bestbookmarks with marks in 503 and 506
            server.enqueue(MockResponse().setBody("""{"bestBookMarks":{"items":[
                {"bookmarkId":"22737189_503_10-30","chapterUid":503,"markText":"所谓命运就是需要各种各样的角色","totalCount":39728},
                {"bookmarkId":"22737189_506_868-903","chapterUid":506,"markText":"其实每时每刻我们都是幸运的","totalCount":81802}
            ]}}"""))
            // 3. webSummary fetches thoughts for up to 2 bookmark chapters (503, 506)
            server.enqueue(MockResponse().setBody("""{"reviews":[
                {"reviewId":"t503","chapterUid":503,"range":"10-30","abstract":"所谓命运就是需要各种各样的角色","content":"503的想法"}
            ]}"""))
            server.enqueue(MockResponse().setBody("""{"reviews":[
                {"reviewId":"t506","chapterUid":506,"range":"868-903","abstract":"其实每时每刻我们都是幸运的","content":"506的想法"},
                {"reviewId":"ch506","chapterUid":506,"content":"全章想法"}
            ]}"""))
            // 4. reviewCount via /web/review/list/best
            server.enqueue(MockResponse().setBody("""{"reviews":[],"reviewsCnt":5557}"""))

            val paragraphs = listOf("所谓命运就是需要各种各样的角色。", "其实每时每刻我们都是幸运的。")
            val bundle = repo.loadChapterSummary("local", "病隙碎笔", "史铁生", 0, "第一节", paragraphs)
            assertEquals("public", bundle.summary?.remoteChapterId)
            assertEquals(5557, bundle.bookReviewCount)
            assertEquals(listOf("t503"), repo.loadParagraphComments(bundle, 0).commentValue().items.map { it.id })
            assertEquals(listOf("t506"), repo.loadParagraphComments(bundle, 1).commentValue().items.map { it.id })
            val chapterItems = repo.loadChapterComments(bundle).commentValue().items.map { it.id }.toSet()
            assertEquals(setOf("t503", "t506", "ch506"), chapterItems)
            // First request must be chapterInfos, not binding chapterIdx=1 "封面"
            val firstReq = requireNotNull(server.takeRequest().requestUrl)
            assertEquals("/web/book/chapterInfos", firstReq.encodedPath)
            val secondReq = requireNotNull(server.takeRequest().requestUrl)
            assertEquals("/web/book/bestbookmarks", secondReq.encodedPath)
            assertNull(secondReq.queryParameter("chapterUid"))
        }
    }

    @Test fun aggregateForceRefreshDoesNotEmitStaleCachedSummary() = runBlocking {
        val store = CommentBindingStore(directory.root.resolve("force-bindings.json")) { clock }
        val cache = CommentCacheStore(directory.root.resolve("force-cache.json"), now = { clock })
        val p = TestAggregateProvider("qidian")
        store.saveSet(CommentBindingSet(localBookKey = "book", sources = listOf(testBinding("qidian")), discoveredAt = 1L))
        val repo = NovelCommentRepository(store, cache, listOf(p), aggregateEnabled = { true }, now = { clock })
        // Warm cache
        val initial = repo.loadChapterSummary("book", "Book", "Author", 0, "Chapter 1 Rain", emptyList())
        assertEquals(1, initial.chapterCommentCount)
        val emitted = mutableListOf<ChapterCommentUiBundle>()
        val refreshed = repo.loadChapterSummary("book", "Book", "Author", 0, "Chapter 1 Rain", emptyList(),
            forceRefresh = true) { emitted += it }
        assertTrue(emitted.none { it.providerStatus["qidian"] == ProviderStatus.LOADING && it.summary != null })
        assertEquals(1, refreshed.chapterCommentCount)
    }

    @Test fun aggregatedChapterSkipsBookOnlyProvidersAndBookReviewsIncludeZongheng() = runBlocking {
        val store = CommentBindingStore(directory.root.resolve("agg-scope-bindings.json")) { clock }
        val cache = CommentCacheStore(directory.root.resolve("agg-scope-cache.json"), now = { clock })
        val queriedChapter = mutableListOf<String>()
        val queriedBook = mutableListOf<String>()
        fun fake(id: String) = object : NovelCommentProvider {
            override val id = id
            override val name = id
            override val supportsAutoMatch = true
            override suspend fun searchBooks(keyword: String) = SourceResult.Success(emptyList<CommentRemoteBook>())
            override suspend fun getChapters(bookId: String) = SourceResult.Success(emptyList<CommentRemoteChapter>())
            override suspend fun getChapterComments(bookId: String, chapterId: String, cursor: String?): SourceResult<NovelCommentPage> {
                queriedChapter += id
                return SourceResult.Success(NovelCommentPage(listOf(NovelCommentItem("c-$id", "甲", content = "章评 $id", providerId = id))))
            }
            override suspend fun getBookReviews(bookId: String, cursor: String?): SourceResult<NovelCommentPage> {
                queriedBook += id
                return SourceResult.Success(NovelCommentPage(listOf(NovelCommentItem("b-$id", "乙", content = "书评 $id", providerId = id)), totalCount = 5))
            }
        }
        val set = CommentBindingSet(localBookKey = "book", sources = listOf("qidian", "zongheng", "ihuaben", "wenku8").map(::testBinding), discoveredAt = 1L)
        store.saveSet(set)
        val summaries = listOf("qidian", "zongheng", "ihuaben", "wenku8").associateWith {
            ChapterCommentSummary(it, it, "$it-book", "$it-chapter", chapterCommentCount = if (it in setOf("qidian", "zongheng")) 1 else 0)
        }
        val bundle = ChapterCommentUiBundle(summary = summaries["qidian"], binding = set.primaryBinding(),
            bindingSet = set, sourceSummaries = summaries, isAggregated = true)
        val repo = NovelCommentRepository(store, cache, listOf("qidian", "zongheng", "ihuaben", "wenku8").map(::fake),
            aggregateEnabled = { true }, now = { clock })

        val chapterPage = repo.loadChapterComments(bundle).commentValue()
        assertEquals(setOf("qidian", "zongheng"), queriedChapter.toSet())
        assertTrue(chapterPage.providerStatus.isEmpty())

        val bookPage = repo.loadBookReviews(bundle).commentValue()
        assertTrue("zongheng" in queriedBook)
        assertTrue(bookPage.items.any { it.providerId == "zongheng" })
    }

    @Test fun progressiveUpdatesEmitBeforeEnrichmentAndCancelWithTheChapter() = runBlocking {
        val started = CompletableDeferred<Unit>()
        val cancelled = CompletableDeferred<Unit>()
        val provider = object : NovelCommentProvider by provider {
            override suspend fun enrichSummary(summary: ChapterCommentSummary): ChapterCommentSummary {
                started.complete(Unit)
                try {
                    kotlinx.coroutines.awaitCancellation()
                } finally {
                    cancelled.complete(Unit)
                }
            }
        }
        val repo = repository(listOf(provider))
        repo.saveBinding(binding())
        val updates = mutableListOf<ChapterCommentUiBundle>()
        val job = async {
            repo.loadChapterSummary("local", "测试书", "作者", 0, "第一章 雨", listOf("正文"),
                onUpdate = { updates.add(it) })
        }
        withTimeout(3_000) { started.await() }
        assertEquals(5, updates.single().paragraphs.getValue(0).totalCount)
        job.cancel()
        withTimeout(3_000) { cancelled.await(); job.join() }
        assertEquals(1, updates.size)
    }

    private fun repository(providers: List<NovelCommentProvider> = listOf(provider),
        providerEnabled: (String) -> Boolean = { true },
        directSource: TestNative = native,
        secretStore: CommentSecretStore? = null,
    ) = NovelCommentRepository(
        CommentBindingStore(File(directory.root, "bindings.json")) { clock },
        CommentCacheStore(File(directory.root, "cache.json"), now = { clock }),
        providers, { if (it == "biquge_co") TestNative("biquge_co", false) else directSource.takeIf { source -> source.id == it } },
        { enabled }, { autoMatch }, { clock }, providerEnabled, secretStore,
    )

    private suspend fun loadNative(
        repo: NovelCommentRepository, title: String = "第一章 雨", refresh: Boolean = false, nativeId: String = "native",
    ) =
        repo.loadChapterSummary("local", "测试书", "作者", 0, title, listOf(title, "这是正在阅读的正文"),
            nativeId, "native-book", "native-chapter", refresh)

    private fun binding() = CommentSourceBinding("local", "p", "远端", "remote-book", "测试书", "作者")

    private class TestNative(
        override val id: String = "native",
        override val supportsNovelComments: Boolean = true,
    ) : ComicSource {
        override val name = "原生"
        override val capabilities = SourceCapabilities(supportOnlineText = true)
        var summaries = 0
        var pages = 0
        var summary: (String, String) -> SourceResult<ChapterCommentSummary> = { book, chapter ->
            SourceResult.Success(ChapterCommentSummary(id, name, book, chapter, chapterCommentCount = 9,
                paragraphSummaries = listOf(ParagraphCommentSummary(0, null, 2))))
        }
        override suspend fun search(keyword: String) = SourceResult.Success(emptyList<SearchBook>())
        override suspend fun getDetail(bookId: String) = SourceResult.Error(SourceException.BookNotFound)
        override suspend fun getDownloadInfo(bookId: String): SourceResult<DownloadInfo> = error("Unused")
        override suspend fun login(credential: LoginCredential) = SourceResult.Success(true)
        override suspend fun logout() = Unit
        override suspend fun isLoggedIn() = true
        override suspend fun getChapters(bookId: String) = SourceResult.Success(emptyList<ComicChapter>())
        override suspend fun getChapterImages(chapterId: String) = SourceResult.Success(emptyList<String>())
        override suspend fun getChapterCommentSummary(bookId: String, chapterId: String): SourceResult<ChapterCommentSummary> {
            summaries++
            return summary(bookId, chapterId)
        }
        override suspend fun getParagraphComments(bookId: String, chapterId: String, paragraphIndex: Int, anchorId: String?, cursor: String?) =
            nativePage()
        override suspend fun getChapterComments(bookId: String, chapterId: String, cursor: String?) = nativePage()
        private fun nativePage(): SourceResult<NovelCommentPage> {
            pages++
            return SourceResult.Success(NovelCommentPage(listOf(NovelCommentItem("1", "", content = "native comment", providerId = id))))
        }
    }

    private class TestProvider(
        override val id: String = "p", val remoteAuthor: String = "作者", override val supportsAutoMatch: Boolean = true,
        private val remoteTitle: String = "测试书",
    ) : NovelCommentProvider {
        override val name = "远端"
        var searches = 0
        var catalogues = 0
        var summaries = 0
        var fail = false
        var empty = false
        var catalogueFails = false
        var cancel = false
        var lastParagraph: Int? = null
        var lastAnchor: String? = null
        override suspend fun searchBooks(keyword: String): SourceResult<List<CommentRemoteBook>> {
            searches++
            return SourceResult.Success(listOf(CommentRemoteBook(id, name, "remote-book", remoteTitle, remoteAuthor)))
        }
        override suspend fun getChapters(bookId: String): SourceResult<List<CommentRemoteChapter>> {
            catalogues++
            if (catalogueFails) return SourceResult.Error(SourceException.NetworkError("目录暂不可用"))
            return SourceResult.Success(listOf(CommentRemoteChapter("remote-one", "第一章 雨", 0),
                CommentRemoteChapter("remote-two", "第二章 雪", 1)))
        }
        override suspend fun getChapterCommentSummary(bookId: String, chapterId: String): SourceResult<ChapterCommentSummary> {
            summaries++
            if (cancel) throw CancellationException("test cancellation")
            if (fail) return SourceResult.Error(SourceException.NetworkError("评论暂不可用，请稍后重试"))
            if (empty) return SourceResult.Success(ChapterCommentSummary(id, name, bookId, chapterId))
            return SourceResult.Success(ChapterCommentSummary(id, name, bookId, chapterId,
                paragraphSummaries = listOf(ParagraphCommentSummary(0, null, 5, "anchor"))))
        }
        override suspend fun getParagraphComments(bookId: String, chapterId: String, paragraphIndex: Int, anchorId: String?, cursor: String?):
            SourceResult<NovelCommentPage> {
            lastParagraph = paragraphIndex
            lastAnchor = anchorId
            return SourceResult.Success(NovelCommentPage(listOf(NovelCommentItem("1", "", content = "remote comment", providerId = id))))
        }
        override suspend fun getBookReviews(bookId: String, cursor: String?) =
            SourceResult.Success(NovelCommentPage(listOf(NovelCommentItem("review", "", content = "书评", providerId = id))))

        override suspend fun getCommentReplies(
            bookId: String, chapterId: String, commentId: String, paragraphAnchorId: String?, cursor: String?,
        ): SourceResult<NovelCommentReplyPage> {
            assertEquals(listOf("remote-book", "remote-one", "1", "anchor"), listOf(bookId, chapterId, commentId, paragraphAnchorId))
            return SourceResult.Success(NovelCommentReplyPage(listOf(NovelCommentReply("r", "作者", content = "回复")), "next"))
        }
    }
}
