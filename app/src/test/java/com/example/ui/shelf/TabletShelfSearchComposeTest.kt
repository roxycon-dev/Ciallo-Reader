package com.example.ui.shelf

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.example.data.Book
import com.example.data.favorite.FavoriteEntity
import com.example.data.favorite.FavoriteItem
import com.example.ui.components.LocalRenderQuality
import com.example.ui.components.RenderQuality
import com.example.ui.feedback.LocalReduceMotion
import com.example.ui.theme.MyApplicationTheme
import com.example.ui.wenku.LocalWenkuReduceMotion
import com.example.ui.wenku.WenkuFlightBridge
import kotlin.math.abs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class TabletShelfSearchComposeTest {
    @get:Rule val compose = createComposeRule()

    @Test @Config(qualifiers = "zh-rCN-w800dp-h1280dp-mdpi")
    fun portraitShowsTwoCardsOnTheFirstRow() = verifySearch(2)

    @Test @Config(qualifiers = "zh-rCN-w1280dp-h800dp-mdpi")
    fun landscapeShowsThreeCardsOnTheFirstRow() = verifySearch(3)

    private fun verifySearch(columns: Int) {
        val books = List(4) { index ->
            Book(id = index + 1, title = "Fixture book " + (index + 1), author = "Fixture author", filePath = "")
        }
        val locked = Book(id = 5, title = "Hidden shelf book", author = "Fixture author", filePath = "", category = "Private")
        val favorite = FavoriteItem(FavoriteEntity("fixture", "local", "Hidden favorite", "Fixture author"))
        val favoritesLocked = mutableStateOf(true)
        var opened: Book? = null
        lateinit var search: ShelfSearchState
        compose.setContent {
            MyApplicationTheme {
                CompositionLocalProvider(
                    LocalReduceMotion provides true, LocalWenkuReduceMotion provides true,
                    LocalRenderQuality provides RenderQuality.LOW
                ) {
                    search = rememberShelfSearchState()
                    ShelfSearchPlane(state = search, books = books + locked, favorites = listOf(favorite),
                        inaccessibleCategories = setOf("Private"), favoritesLocked = favoritesLocked.value,
                        onBookClick = { opened = it }, onFavoriteClick = {}) {}
                }
            }
        }
        compose.runOnIdle { search.open() }
        compose.onNodeWithTag("shelf_search_results").assertIsDisplayed()
        val first = compose.onNodeWithText(books.first().title).assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        val lastInRow = compose.onNodeWithText(books[columns - 1].title).assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        val next = compose.onNodeWithText(books[columns].title).assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        assertTrue(lastInRow.left > first.right)
        assertTrue(abs(lastInRow.top - first.top) <= 1f)
        assertTrue(next.top > first.bottom)
        compose.onNodeWithText(locked.title).assertDoesNotExist()
        compose.onNodeWithText(favorite.favorite.title).assertDoesNotExist()
        compose.onNodeWithText(books[columns - 1].title).performClick()
        compose.runOnIdle {
            assertEquals(books[columns - 1], opened)
            WenkuFlightBridge.cancel()
            favoritesLocked.value = false
        }
        compose.onNodeWithText(favorite.favorite.title).assertIsDisplayed()
    }
}
