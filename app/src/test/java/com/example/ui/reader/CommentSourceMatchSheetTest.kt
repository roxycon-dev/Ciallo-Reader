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
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import com.example.comments.ChapterCommentSummary
import com.example.comments.ChapterCommentUiBundle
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
                    CommentSourceMatchSheet(repository, book, load, onChanged = { changes += it }, onClose = {})
                }
            }
        }

        compose.onNodeWithText(first.name).assertIsSelected()
        waitForResult(first.resultTitle(book.title))
        compose.onNodeWithText("找到 1 本匹配书籍").assertIsDisplayed()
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
        assertEquals(listOf(book.title, "诡秘之主", "大奉打更人"), second.queries.toList())
        compose.onNodeWithText(title).performTouchInput { click() }
        compose.waitUntil(5_000) { changes.isNotEmpty() }
        compose.runOnIdle { assertEquals(listOf(true), changes) }
        val binding = runBlocking { bindings.get(book.localBookKey) }
        assertEquals(second.id, binding?.providerId)
        assertEquals("大奉打更人", binding?.remoteBookId)
        assertEquals(title, binding?.remoteBookTitle)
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
