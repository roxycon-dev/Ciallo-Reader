package com.example.ui

import androidx.activity.ComponentActivity
import androidx.compose.runtime.*
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.example.data.*
import com.example.data.favorite.favoriteKey
import com.example.god.*
import com.example.ui.components.LocalRenderQuality
import com.example.ui.components.RenderQuality
import com.example.ui.feedback.LocalReduceMotion
import com.example.ui.theme.MyApplicationTheme
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "zh-rCN-w320dp-h710dp-320dpi")
class GodRankingAccessTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private val secret = "合成私密卷"
    private val normal = "合成公开卷"
    private val open = CategoryEntity(1, DEFAULT_CATEGORY)
    private val locked = CategoryEntity(7, "locked", true)
    private val book = Book(id = 42, title = secret, filePath = "fixture", contentType = "COMIC",
        category = locked.name, sourceId = "source", comicId = "work::opaque")
    private val ordinary = Book(id = 43, title = normal, filePath = "fixture", contentType = "COMIC")
    private val hidden = GodMomentEntity(id = 701, bookId = "local_42", chapterId = "42",
        bookTitle = secret, title = secret, titleIsCustom = true, note = "合成测试随笔", chapterNumber = 1)
    private val visible = hidden.copy(id = 702, bookId = "43", chapterId = "43", bookTitle = normal,
        title = normal, note = "", rating = 4.5f)
    private val favorites = listOf(favoriteKey("source", "favorite::opaque"))
    private val index = PublicationIndex.build(listOf(book, ordinary), listOf(open, locked), favorites)!!
    private val restricted = GodRankingAccess(true, index, emptySet(), favoritesLocked = true)

    @Test fun recognizesBothLocalFormatsAndKeepsMissingIdentitiesPrivate() {
        val all = listOf(hidden, hidden.copy(bookId = "42"), visible)
        assertEquals(listOf(visible), restricted.visible(all))
        assertTrue(restricted.copy(index = null).visible(all).isEmpty())
        assertEquals(all, restricted.copy(unlocked = setOf(locked.id)).visible(all))
        assertFalse(restricted.copy(unlocked = setOf(open.id)).permits(hidden))
        for (raw in listOf("local_91", "91", "local_0", "local_-3", "42x", "unknown", "::x", "x::")) {
            val stale = hidden.copy(bookId = raw)
            assertFalse(raw, restricted.permits(stale))
            assertTrue(raw, restricted.copy(privacy = false, index = null).permits(stale))
        }
        assertFalse(restricted.permits(visible.copy(contentType = "novel")))
    }

    @Test fun protectsFavoriteKeysAndAllDownloadedCopiesWithoutPrefixOrTitleMatching() {
        val saved = hidden.copy(bookId = favoriteKey("source", "work::opaque"))
        val favorite = hidden.copy(bookId = favorites.single())
        assertEquals("favorite::opaque", rankingOnlineKey(favorite.bookId)?.comicId)
        assertFalse(restricted.permits(saved))
        assertTrue(restricted.copy(unlocked = setOf(locked.id)).permits(saved))
        assertFalse(restricted.permits(favorite))
        assertTrue(restricted.copy(favoritesLocked = false).permits(favorite))
        assertTrue(restricted.permits(hidden.copy(bookId = "source::favorite")))
        assertTrue(restricted.permits(hidden.copy(bookId = "other::favorite::opaque")))
        val linked = PublicationIndex.build(
            listOf(book, ordinary.copy(sourceId = "source", comicId = "favorite::opaque")),
            listOf(open, locked), favorites,
        )
        assertFalse(restricted.copy(index = linked).permits(visible))
        assertTrue(restricted.copy(index = linked, favoritesLocked = false).permits(visible))
    }

    @Test fun bothEntriesDropOldTitlesOnRelockWhileAnOrdinaryEntryRemains() {
        val total = MutableStateFlow(1200L)
        var full by mutableStateOf(false)
        var access by mutableStateOf(restricted)
        val unlocked = restricted.copy(unlocked = setOf(locked.id))
        val all = listOf(hidden, visible)
        compose.setContent {
            MyApplicationTheme {
                CompositionLocalProvider(LocalRenderQuality provides RenderQuality.MINIMAL, LocalReduceMotion provides true) {
                    val allowed = access.visible(all)
                    if (full) {
                        key(allowed) {
                            GodRankingScreen(allowed, GodRankingStyle.PODIUM, false, {}, {}, {}, {})
                        }
                    } else {
                        StatisticsScreen(
                            books = listOf(book, ordinary), totalReadTimeSecondsFlow = total,
                            plateCategories = listOf(open, locked), plateIncognito = false,
                            godMoments = allowed, godStyle = GodRankingStyle.PODIUM, godGyroEnabled = false,
                        )
                    }
                }
            }
        }
        fun lockedState() {
            compose.onAllNodesWithText(secret, substring = true, useUnmergedTree = true).assertCountEquals(0)
            compose.onAllNodesWithText("合成测试随笔", substring = true, useUnmergedTree = true).assertCountEquals(0)
            compose.onAllNodesWithText(normal, substring = true).onFirst().assertIsDisplayed()
        }
        compose.onAllNodes(hasScrollToIndexAction()).onFirst().performScrollToIndex(4)
        lockedState()
        compose.runOnIdle { access = unlocked }
        compose.onAllNodesWithText(secret, substring = true).onFirst().assertIsDisplayed()
        compose.runOnIdle { access = restricted }
        lockedState()
        compose.runOnIdle { full = true }
        lockedState()
        compose.runOnIdle { access = unlocked }
        compose.onAllNodesWithText(secret, substring = true).onFirst().assertIsDisplayed()
        compose.runOnIdle { access = restricted }
        lockedState()
        compose.runOnIdle { access = restricted.copy(index = null) }
        compose.onAllNodesWithText(normal, substring = true, useUnmergedTree = true).assertCountEquals(0)
        compose.runOnIdle { access = restricted.copy(privacy = false, index = null) }
        compose.onAllNodesWithText(secret, substring = true).onFirst().assertIsDisplayed()
    }
}
