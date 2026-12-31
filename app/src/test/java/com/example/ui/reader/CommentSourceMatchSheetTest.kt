package com.example.ui.reader

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotFocused
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.click
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import com.example.comments.ChapterCommentSummary
import com.example.comments.ChapterCommentUiBundle
import com.example.comments.CommentBindingSet
import com.example.comments.CommentBindingStore
import com.example.comments.CommentCacheStore
import com.example.comments.CommentRemoteBook
import com.example.comments.CommentRemoteChapter
import com.example.comments.CommentSourceBinding
import com.example.comments.NovelCommentProvider
import com.example.comments.NovelCommentRepository
import com.example.source.SourceResult
import com.example.ui.theme.MyApplicationTheme
import com.example.ui.wenku.LocalWenkuDecorativeMotion
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.util.concurrent.CopyOnWriteArrayList

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], qualifiers = "zh-rCN-w360dp-h480dp-320dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class CommentSourceMatchSheetTest {
    @get:Rule val compose = createComposeRule()
    @get:Rule val directory = TemporaryFolder()

    @Test fun searchesOnOpenProviderTapButtonTapAndImeThenSavesTheDisplayedResult() {
        val bindings = CommentBindingStore(directory.root.resolve("bindings.json"))
        val first = SearchProvider("weread", "微信读书")
        val pending = CompletableDeferred<Unit>()
        val second = SearchProvider("jjwxc", "晋江文学城", pending)
        val repository = NovelCommentRepository(bindings, CommentCacheStore(directory.root.resolve("cache.json")),
            listOf(first, second))
        val changes = CopyOnWriteArrayList<Boolean>()
        val book = ReaderCommentBook("local-book", "剑来", "烽火戏诸侯", null, null)
        val load = ReaderCommentLoad(loading = false)

        compose.setContent {
            MyApplicationTheme {
                CompositionLocalProvider(LocalWenkuDecorativeMotion provides false) {
                    CommentSourceMatchSheet(repository, book, load, onChanged = { changes += it }, onClose = {}, initialProviderId = first.id)
                }
            }
        }

        compose.onNodeWithText("全部").assertIsDisplayed()
        compose.onNodeWithText(first.name).assertIsSelected()
        waitForResult(first.resultTitle(book.title))
        compose.onNodeWithText("精准匹配").assertIsDisplayed()
        compose.onNodeWithText("书名一致").assertIsDisplayed()
        assertEquals(listOf(book.title), first.queries.toList())

        val field = compose.onNode(hasSetTextAction())
        field.performTouchInput { click() }.assertIsFocused()
        compose.onNodeWithText(second.name).performTouchInput { click() }.assertIsSelected()
        compose.onNodeWithText("晋江文学城 · 免配置 · 章节评论、段评与回复").assertDoesNotExist()
        compose.onNodeWithText(first.name).assertIsNotSelected()
        field.assertIsNotFocused()
        compose.onNodeWithText(first.resultTitle(book.title)).assertDoesNotExist()
        compose.onNode(SemanticsMatcher.keyIsDefined(SemanticsProperties.ProgressBarRangeInfo)).assertIsDisplayed()
        assertEquals(listOf(book.title), second.queries.toList())
        pending.complete(Unit)
        waitForResult(second.resultTitle(book.title))

        field.performTouchInput { click() }.performTextReplacement("诡秘之主")
        compose.onNodeWithText("搜索").performTouchInput { click() }
        field.assertIsNotFocused()
        waitForResult(second.resultTitle("诡秘之主"))

        field.performTouchInput { click() }.performTextReplacement("大奉打更人")
        field.performImeAction()
        field.assertIsNotFocused()
        val title = second.resultTitle("大奉打更人")
        waitForResult(title)
        assertTrue(second.queries.containsAll(listOf(book.title, "诡秘之主", "大奉打更人")))
        compose.onNodeWithText(title).performTouchInput { click() }
        compose.waitUntil(5_000) { changes.isNotEmpty() }
        compose.runOnIdle { assertEquals(listOf(true), changes) }
        val binding = runBlocking { bindings.get(book.localBookKey) }
        assertEquals(second.id, binding?.providerId)
        assertEquals("大奉打更人", binding?.remoteBookId)
        assertEquals(title, binding?.remoteBookTitle)
    }

    @Test fun allProvidersSearchShowsRankedBadgesAndQuickQueries() {
        val bindings = CommentBindingStore(directory.root.resolve("all-bindings.json"))
        val first = SearchProvider("weread", "微信读书")
        val second = SearchProvider("jjwxc", "晋江文学城")
        val repository = NovelCommentRepository(bindings, CommentCacheStore(directory.root.resolve("all-cache.json")),
            listOf(first, second))
        val book = ReaderCommentBook("local-all", "繁花：上海往事", "金宇澄", null, null)
        val load = ReaderCommentLoad(loading = false)

        compose.setContent {
            MyApplicationTheme {
                CompositionLocalProvider(LocalWenkuDecorativeMotion provides false) {
                    CommentSourceMatchSheet(repository, book, load, onChanged = {}, onClose = {})
                }
            }
        }

        compose.onNodeWithText("全部").assertIsDisplayed()
        compose.onNodeWithTag("comment-quick-queries").assertIsDisplayed()
        waitForResult(first.resultTitle(book.title))
        waitForResult(second.resultTitle(book.title))
    }

    @Test fun preselectsAndSearchesRequestedProviderEvenWhenAlreadyBound() {
        val first = SearchProvider("weread", "微信读书")
        val second = SearchProvider("jjwxc", "晋江文学城")
        val repository = NovelCommentRepository(CommentBindingStore(directory.root.resolve("bindings.json")),
            CommentCacheStore(directory.root.resolve("cache.json")), listOf(first, second))
        val book = ReaderCommentBook("local", "剑来", "烽火戏诸侯", null, null)
        val oldBinding = CommentSourceBinding(book.localBookKey, first.id, first.name, "123", book.title, book.author)
        val load = ReaderCommentLoad(false).apply {
            comments = ReaderChapterComments(chapterCommentParagraphs("第一段"), ChapterCommentUiBundle(binding = oldBinding))
        }
        compose.setContent {
            MyApplicationTheme {
                CompositionLocalProvider(LocalWenkuDecorativeMotion provides false) {
                    CommentSourceMatchSheet(repository, book, load, onChanged = {}, onClose = {}, initialProviderId = second.id)
                }
            }
        }
        compose.onNodeWithText("切换评论源").assertIsDisplayed()
        compose.onNodeWithText(second.name).assertIsSelected()
        waitForResult(second.resultTitle(book.title))
        assertEquals(emptyList<String>(), first.queries.toList())
        assertEquals(listOf(book.title), second.queries.toList())
        compose.onNodeWithText("微信读书 · 烽火戏诸侯").assertExists()
    }

    @Test fun aggregateMatchingAddsDisablesOffsetsAndExcludesASibling() {
        val bindings = CommentBindingStore(directory.root.resolve("aggregate-bindings"))
        val first = SearchProvider("qidian", "起点")
        val second = SearchProvider("jjwxc", "晋江文学城")
        val repository = NovelCommentRepository(bindings, CommentCacheStore(directory.root.resolve("aggregate-cache")),
            listOf(first, second), aggregateEnabled = { true })
        val book = ReaderCommentBook("local", "剑来", "烽火戏诸侯", null, null)
        val primary = CommentSourceBinding("local", "qidian", "起点", "123", "起点版", manual = true)
        val set = CommentBindingSet(localBookKey = "local", activeProviderId = "qidian", sources = listOf(primary))
        runBlocking { bindings.saveSet(set) }
        val load = ReaderCommentLoad(false).apply {
            comments = ReaderChapterComments(chapterCommentParagraphs("第一段"),
                ChapterCommentUiBundle(binding = primary, bindingSet = set))
        }
        compose.setContent {
            MyApplicationTheme {
                CompositionLocalProvider(LocalWenkuDecorativeMotion provides false) {
                    CommentSourceMatchSheet(repository, book, load, onChanged = {}, onClose = {}, initialProviderId = second.id)
                }
            }
        }
        val title = second.resultTitle(book.title)
        waitForResult(title)
        compose.onNodeWithText(title).performClick()
        fun stored() = runBlocking { bindings.getSet("local") }
        compose.waitUntil(5_000) { stored()?.sources?.size == 2 }
        val list = compose.onNodeWithTag("comment-match-list")
        list.performScrollToNode(hasText("搜索结果 · 1 本"))
        compose.onNodeWithText("搜索结果 · 1 本").assertIsDisplayed()
        list.performScrollToNode(hasTestTag("comment-bound-jjwxc"))
        compose.onNodeWithContentDescription("晋江").assertIsOn().performClick()
        compose.waitUntil(5_000) {
            compose.onAllNodes(hasContentDescription("晋江") and
                SemanticsMatcher.expectValue(SemanticsProperties.ToggleableState, ToggleableState.Off))
                .fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithContentDescription("晋江").assertIsOff()
        assertEquals(true, stored()?.sources?.last()?.disabled)
        val offset = hasText("+1") and hasAnyAncestor(hasTestTag("comment-bound-qidian"))
        list.performScrollToNode(offset)
        compose.onNode(offset).performClick()
        compose.waitUntil(5_000) { stored()?.sources?.first()?.chapterOffset == 1 }
        list.performScrollToNode(hasTestTag("comment-bound-jjwxc"))
        val removeJjwxc = hasContentDescription("移除") and hasAnyAncestor(hasTestTag("comment-bound-jjwxc"))
        compose.onNode(removeJjwxc).assertIsDisplayed().performClick()
        compose.waitUntil(5_000) { stored()?.excludedProviderIds == setOf("jjwxc") }
        assertEquals("qidian", stored()?.sources?.single()?.providerId)
    }

    @Test fun aggregateTappingBoundCardOpensCommentsAndNewBindShowsConfirmation() {
        val bindings = CommentBindingStore(directory.root.resolve("agg-confirm-bindings"))
        val first = SearchProvider("qidian", "起点")
        val second = SearchProvider("jjwxc", "晋江文学城")
        val repository = NovelCommentRepository(bindings, CommentCacheStore(directory.root.resolve("agg-confirm-cache")),
            listOf(first, second), aggregateEnabled = { true })
        val book = ReaderCommentBook("local", "剑来", "烽火戏诸侯", null, null)
        val primary = CommentSourceBinding("local", "qidian", "起点", "123", "起点版", manual = true)
        val set = CommentBindingSet(localBookKey = "local", activeProviderId = "qidian", sources = listOf(primary))
        runBlocking { bindings.saveSet(set) }
        val load = ReaderCommentLoad(false).apply {
            comments = ReaderChapterComments(chapterCommentParagraphs("第一段"),
                ChapterCommentUiBundle(binding = primary, bindingSet = set))
        }
        val changes = CopyOnWriteArrayList<Boolean>()
        compose.setContent {
            MyApplicationTheme {
                CompositionLocalProvider(LocalWenkuDecorativeMotion provides false) {
                    CommentSourceMatchSheet(repository, book, load, onChanged = { changes += it }, onClose = {}, initialProviderId = second.id)
                }
            }
        }
        val title = second.resultTitle(book.title)
        val list = compose.onNodeWithTag("comment-match-list")
        waitForResult(title)
        list.performScrollToNode(hasText("添加绑定"))
        compose.onNodeWithText("添加绑定").assertIsDisplayed()
        compose.onNodeWithText(title).performClick()
        compose.waitUntil(5_000) { compose.onAllNodesWithText("查看评论").fetchSemanticsNodes().isNotEmpty() }
        list.performScrollToNode(hasText("已绑定 · 查看评论"))
        compose.onNodeWithText("已绑定 · 查看评论").assertIsDisplayed()
        compose.onNodeWithText(title).performClick()
        compose.waitUntil(5_000) { true in changes }
    }

    private fun waitForResult(title: String) {
        compose.waitUntil(5_000) { compose.onAllNodesWithText(title).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText(title).assertIsDisplayed()
    }

    private class SearchProvider(
        override val id: String, override val name: String, private val pending: CompletableDeferred<Unit>? = null,
    ) : NovelCommentProvider {
        override val supportsAutoMatch = true
        val queries = CopyOnWriteArrayList<String>()

        fun resultTitle(query: String) = "$query（$name）"

        override suspend fun searchBooks(keyword: String): SourceResult<List<CommentRemoteBook>> {
            queries += keyword
            pending?.await()
            return SourceResult.Success(listOf(CommentRemoteBook(id, name, keyword, resultTitle(keyword), "烽火戏诸侯")))
        }

        override suspend fun getChapters(bookId: String) = SourceResult.Success(emptyList<CommentRemoteChapter>())
    }
}
