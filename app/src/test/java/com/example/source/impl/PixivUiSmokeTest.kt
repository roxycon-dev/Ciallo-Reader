package com.example.source.impl

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.example.source.SearchBook
import com.example.ui.pixiv.PixivMasonryFeed
import com.example.ui.pixiv.pixivMasonryAspectRatio
import com.example.ui.theme.MyApplicationTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34])
class PixivUiSmokeTest {
    @get:Rule val compose = createComposeRule()

    @Test fun proportionsKeepWideAndTallArtWithoutAllowingExtremeCards() {
        assertEquals(.55f, pixivMasonryAspectRatio(100, 900))
        assertEquals(1.75f, pixivMasonryAspectRatio(900, 100))
        assertEquals(1.2f, pixivMasonryAspectRatio(120, 100))
        assertEquals(1f, pixivMasonryAspectRatio(null, 100))
    }

    @Test fun galleryShowsOnlyPixivAndCardClickReturnsTheExactWork() {
        var selected: SearchBook? = null
        val ours = SearchBook("15", "pixiv", "Pixiv fixture", "Artist")
        val other = SearchBook("16", "other", "Non Pixiv fixture", "Artist")
        compose.setContent {
            MyApplicationTheme {
                PixivMasonryFeed(
                    books = listOf(ours, other),
                    modifier = Modifier.fillMaxSize(),
                    onOpen = { selected = it },
                    cover = { _, _, _ -> Text("Synthetic thumbnail") },
                )
            }
        }
        compose.onNodeWithTag("pixiv_masonry").assertExists()
        compose.onNodeWithText("Non Pixiv fixture").assertDoesNotExist()
        compose.onNodeWithText("Pixiv fixture").performClick()
        compose.runOnIdle { assertEquals(ours, selected) }
    }
}
