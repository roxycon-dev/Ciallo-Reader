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
import com.example.ui.pixiv.pixivRelatedCoverUrl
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

    @Test fun relatedCoverPrefersBookCoverWhenImagePagesAreEmpty() {
        val coverUrl = "https://i.pximg.net/c/600x1200_90/img-master/img/2026/01/01/00/00/00/123456_p0_master1200.jpg"
        val fallbackUrl = "https://i.pximg.net/c/600x1200_90/img-master/img/2026/01/01/00/00/00/654321_p0_master1200.jpg"
        val fromBookCover = PixivWork(
            book = SearchBook("123456", "pixiv", "Related", "Artist", cover = coverUrl),
            width = 1000, height = 1400, pageCount = 1, type = "illust",
            bookmarks = 10, views = 100, bookmarked = false, isAi = false, restricted = false,
            tags = emptyList(), imagePages = emptyList(),
        )
        assertEquals(coverUrl, pixivRelatedCoverUrl(fromBookCover))

        val fromImagePages = fromBookCover.copy(
            book = fromBookCover.book.copy(cover = null),
            imagePages = listOf(PixivImagePage(previewUrl = fallbackUrl, originalUrl = null)),
        )
        assertEquals(fallbackUrl, pixivRelatedCoverUrl(fromImagePages))

        val untrusted = fromBookCover.copy(
            book = fromBookCover.book.copy(cover = "https://evil.example/a.jpg"),
            imagePages = emptyList(),
        )
        assertEquals(null, pixivRelatedCoverUrl(untrusted))
    }
}
