package com.example.ui

import androidx.activity.ComponentActivity
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.lifecycle.SavedStateHandle
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.example.data.*
import com.example.ui.feedback.LocalReduceMotion
import com.example.ui.reader.*
import com.example.ui.theme.MyApplicationTheme
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = "zh-rCN-w320dp-h640dp-320dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ListeningMiniPillTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private val book = Book(id = 42, title = "纸上的长夜", author = "作者", filePath = "", category = "A")
    private val chapter = ListeningChapter("local:42", "2", book.title, "第三章", spokenParagraphs("甲\n乙\n丙"))
    private val paused = ListeningState(chapter, paragraph = 1)
    private fun fixtureTarget(
        identity: ListeningIdentity, books: List<Book>, groups: List<CategoryEntity>,
        privacy: Boolean, privateFavorites: Boolean, incognito: Boolean,
    ) = visibleListeningTarget(identity, books, PublicationIndex.build(books, groups, emptyList()),
        privacy, privateFavorites, incognito)

    private val visible = requireNotNull(fixtureTarget(
        paused.identity()!!, listOf(book), emptyList(), false, false, false,
    ))

    @Test fun identityIsOpaqueAndPrivacyChecksFailClosed() {
        val locked = listOf(CategoryEntity(id = 7, name = "A", isProtected = true))
        val local = paused.identity()!!
        assertNull(fixtureTarget(local, listOf(book), locked, true, false, false))
        assertNull(fixtureTarget(local, listOf(book), emptyList(), true, false, false))
        assertNull(fixtureTarget(local, emptyList(), emptyList(), false, false, false))
        assertNull(fixtureTarget(local, listOf(book), emptyList(), false, false, true))
        val remote = ListeningOnlineBook("a:b", "work:https://example.invalid/book", "作者", null)
        val online = ListeningIdentity(remote.key, "另一本书", remote)
        assertNull(fixtureTarget(online, emptyList(), locked, true, true, false))
        val normal = fixtureTarget(online, emptyList(), locked, true, false, false)
        assertEquals(remote, normal?.online)
        assertNull(fixtureTarget(online.copy(key = "online:other"), emptyList(), locked, false, false, false))
        assertNull(paused.copy(finished = true).identity())
        assertNull(ListeningState().identity())
        assertTrue(miniRouteAllowed("home"))
        assertTrue(miniRouteAllowed("downloads"))
        for (route in listOf("reader/{bookId}", "splash", "onboarding", "device_transfer",
            "credential_vault", "god_editor/{momentId}", "novel_reader_online", null)) {
            assertFalse(miniRouteAllowed(route))
        }
        assertEquals(2, listeningJumpIndex("2", null, 3))
        assertEquals(1, listeningJumpIndex("opaque:2", listOf("a", "opaque:2"), 2))
        assertNull(listeningJumpIndex("3", null, 3))
        assertNull(listeningJumpIndex("2", listOf("a", "b", "c"), 3))
    }

    @Test fun categoryResolutionNeverTreatsAnUnknownOrAmbiguousRowAsPublic() {
        val local = paused.identity()!!
        val ordinary = CategoryEntity(2, "A")
        val default = CategoryEntity(1, DEFAULT_CATEGORY)
        fun shown(name: String, rows: List<CategoryEntity>, privacy: Boolean = true): Boolean =
            fixtureTarget(local, listOf(book.copy(category = name)), rows, privacy, false, false) != null
        assertTrue(shown("A", listOf(ordinary)))
        assertFalse(shown("A", listOf(default)))
        assertFalse(shown("A", listOf(ordinary, ordinary.copy(id = 9))))
        assertFalse(shown("A", listOf(ordinary, ordinary.copy(id = 9, isProtected = true))))
        assertTrue(shown("A", emptyList(), privacy = false))
        assertFalse(shown("orphan", listOf(default)))
        for (legacy in listOf("", "未分类", "全部", DEFAULT_CATEGORY)) {
            assertTrue(shown(legacy, listOf(default)))
            assertFalse(shown(legacy, listOf(ordinary)))
            assertFalse(shown(legacy, listOf(default.copy(isProtected = true))))
            assertFalse(shown(legacy, listOf(default, default.copy(id = 4))))
        }
        assertFalse(shown("未分类", listOf(default, CategoryEntity(5, "未分类", true))))
        val origin = ListeningOnlineBook("source", "remote", "author", null)
        val remote = ListeningIdentity(origin.key, "在线", origin)
        val saved = book.copy(sourceId = "source", comicId = "remote")
        assertNull(fixtureTarget(remote, listOf(saved), listOf(default), true, false, false))
        assertNotNull(fixtureTarget(remote, listOf(saved), listOf(ordinary), true, false, false))
        assertNotNull(fixtureTarget(remote, emptyList(), listOf(default), true, false, false))
    }

    @Test fun shortDragsCancelAndBothDirectionsStopOnlyOnce() {
        assertFalse(dismissListeningPill(30f, 400, 1f))
        assertFalse(dismissListeningPill(80f, 640, 2f))
        assertTrue(dismissListeningPill(-164f, 640, 2f))
        assertFalse(dismissListeningPill(Float.NaN, 640, 2f))
        assertEquals(2f / 3f, paused.paragraphProgress(), .0001f)
        val state = mutableStateOf(paused)
        var opens = 0
        var toggles = 0
        var stops = 0
        compose.setContent {
            MyApplicationTheme {
                CompositionLocalProvider(
                    LocalReduceMotion provides true,
                    LocalDensity provides Density(LocalDensity.current.density, 1.5f),
                ) {
                    ListeningPillContent(visible, state.value, 76.dp, { opens++ }, {
                        toggles++
                        state.value = state.value.copy(playing = !state.value.playing)
                    }, { stops++ })
                }
            }
        }
        val pill = compose.onNodeWithTag("listening_mini_pill")
        val toggle = compose.onNodeWithTag("listening_mini_toggle")
        toggle.assertIsDisplayed().assertHeightIsAtLeast(48.dp).performClick()
        compose.onNodeWithContentDescription("暂停").assertIsDisplayed()
        compose.onNodeWithTag("listening_mini_open").performClick()
        assertEquals(1, opens)
        assertEquals(1, toggles)
        assertEquals(0, stops)
        pill.performTouchInput { swipeLeft() }
        pill.performTouchInput { swipeRight() }
        assertEquals(2, stops)
        assertEquals(1, opens)
        assertEquals(1, toggles)
        val actions = compose.onNodeWithTag("listening_mini_open")
            .fetchSemanticsNode().config[SemanticsActions.CustomActions]
        compose.runOnIdle { assertTrue(actions.single().action()) }
        assertEquals(3, stops)
    }

    @Test fun sharedManagerPausesResumesAtTheSameParagraphAndStops() {
        compose.runOnUiThread {
            val manager = TtsManager(compose.activity)
            try {
                manager.play(chapter, 1, 1f, 1f)
                assertTrue(manager.state.value.preparing || manager.state.value.playing)
                manager.toggleFromMiniPlayer("local:999")
                assertTrue(manager.state.value.preparing || manager.state.value.playing)
                manager.toggleFromMiniPlayer(chapter.bookKey)
                assertFalse(manager.state.value.preparing)
                assertFalse(manager.state.value.playing)
                assertEquals(1, manager.state.value.paragraph)
                manager.toggleFromMiniPlayer(chapter.bookKey)
                assertEquals(chapter, manager.state.value.chapter)
                assertEquals(1, manager.state.value.paragraph)
                assertTrue(manager.state.value.preparing || manager.state.value.playing)
                manager.stop()
                assertNull(manager.state.value.chapter)
                assertEquals(0, manager.state.value.timer)
            } finally {
                manager.release()
            }
        }
    }

    @Test fun returningToPreviousPageDuringSlowChapterDoesNotReissueTheFailedJump() {
        checkAbandonedChapter(destination = 0)
    }

    @Test fun choosingAnotherChapterBeforeLayoutWinsEvenIfTheTargetLaterLoads() {
        checkAbandonedChapter(destination = 3)
    }

    private fun checkAbandonedChapter(destination: Int) {
        val handle = SavedStateHandle().apply { this[JUMP_TO_LISTENING] = true }
        var current by mutableIntStateOf(0)
        var ready by mutableStateOf(false)
        val requests = mutableListOf<Int>()
        val positions = mutableListOf<Int>()
        val manager = compose.runOnUiThread {
            TtsManager(compose.activity).apply {
                followText = false
                play(chapter, 1, 1f, 1f)
                pause()
            }
        }
        try {
            compose.setContent {
                CompositionLocalProvider(LocalListeningJump provides handle) {
                    PendingListeningJump(
                        manager, chapter.bookKey, null, 4, current, ready,
                        onChapter = { requests += it; current = it },
                        onParagraph = { positions += it },
                    )
                }
            }
            compose.runOnIdle {
                assertEquals(listOf(2), requests)
                assertEquals(2, current)
                assertFalse(ready)
                assertFalse(handle.contains(JUMP_TO_LISTENING))
                // Simulates returnToLastPage() or a new TOC choice before B is ready.
                current = destination
            }
            compose.runOnIdle {
                assertEquals("Do not pull the user back to B", listOf(2), requests)
                assertEquals(destination, current)
                assertFalse(handle.contains(JUMP_TO_LISTENING))
                ready = true
            }
            compose.runOnIdle {
                assertTrue(positions.isEmpty())
                current = 2
            }
            compose.runOnIdle {
                assertTrue("The next ordinary visit to B must not jump", positions.isEmpty())
                assertEquals(listOf(2), requests)
            }
        } finally {
            compose.runOnUiThread { manager.release() }
        }
    }

    @Test fun explicitTapRestoresPausedChapterThenParagraphOnceEvenWithFollowOff() {
        val handle = SavedStateHandle().apply { this[JUMP_TO_LISTENING] = true }
        val chapterIndex = mutableIntStateOf(0)
        val ready = mutableStateOf(false)
        val positions = mutableListOf<Int>()
        val manager = compose.runOnUiThread {
            TtsManager(compose.activity).apply {
                followText = false
                play(chapter, 1, 1f, 1f)
                pause()
            }
        }
        try {
            compose.setContent {
                CompositionLocalProvider(LocalListeningJump provides handle) {
                    PendingListeningJump(
                        manager, chapter.bookKey, null, 4, chapterIndex.intValue, ready.value,
                        onChapter = { chapterIndex.intValue = it },
                        onParagraph = { positions += it },
                    )
                }
            }
            compose.runOnIdle {
                assertEquals(2, chapterIndex.intValue)
                assertTrue(positions.isEmpty())
                ready.value = true
            }
            compose.runOnIdle {
                assertEquals(listOf(1), positions)
                assertFalse(handle.contains(JUMP_TO_LISTENING))
                assertFalse(manager.followText)
                chapterIndex.intValue = 3
            }
            compose.runOnIdle {
                assertEquals(3, chapterIndex.intValue)
                assertEquals(listOf(1), positions)
            }
        } finally {
            compose.runOnUiThread { manager.release() }
        }
    }
}
