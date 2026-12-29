package com.example.ui

import androidx.activity.ComponentActivity
import androidx.compose.runtime.*
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.lifecycle.SavedStateHandle
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.example.data.*
import com.example.i18n.AppLanguage
import com.example.i18n.AppLocale
import com.example.ui.components.PlayPauseMorphButton
import com.example.ui.feedback.LocalReduceMotion
import com.example.ui.reader.*
import com.example.ui.theme.MyApplicationTheme
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlinx.coroutines.flow.MutableStateFlow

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

    @Config(qualifiers = "en-rUS-w360dp-h640dp-320dpi")
    @Test fun listeningTransportFitsAt360DpWithShortCaptionsAndFullDescriptions() {
        val previousLanguage = AppLocale.language
        val manager = compose.runOnUiThread {
            AppLocale.language = AppLanguage.EN
            TtsManager(compose.activity)
        }
        try {
            val captionLayouts = mutableMapOf<String, TextLayoutResult>()
            compose.setContent {
                MyApplicationTheme {
                    Box(Modifier.fillMaxWidth().padding(horizontal = 22.dp)) {
                        ListeningTransportRow(manager, true, true, {}, {}, Modifier.testTag("transport"),
                            onCaptionLayout = { captionLayouts[it.layoutInput.text.text] = it }) {
                            PlayPauseMorphButton(false, {}, sizeDp = 64, motion = false, haptic = false)
                        }
                    }
                }
            }
            val row = compose.onNodeWithTag("transport").getUnclippedBoundsInRoot()
            assertEquals(316f, (row.right - row.left).value, 1f)
            val descriptions = listOf("Previous chapter", "Previous sentence", "Play", "Next sentence", "Next chapter")
            val buttons = descriptions.map { description ->
                compose.onNodeWithContentDescription(description).assertHasClickAction().assertIsDisplayed()
                    .getUnclippedBoundsInRoot().also { bounds ->
                        assertTrue(bounds.left >= row.left && bounds.right <= row.right)
                        assertTrue(bounds.right - bounds.left >= 48.dp)
                    }
            }
            assertTrue(buttons.zipWithNext().all { (first, second) -> first.right <= second.left })

            fun assertCaptions(captions: List<String>) {
                compose.runOnIdle {
                    assertEquals(captions.toSet(), captionLayouts.keys)
                    for ((caption, layout) in captionLayouts) {
                        assertEquals(caption, 1, layout.lineCount)
                        assertFalse(caption, layout.hasVisualOverflow)
                    }
                }
                for (caption in captions) {
                    compose.onNodeWithText(caption, useUnmergedTree = true).assertDoesNotExist()
                }
            }
            assertCaptions(listOf("Prev ch.", "Prev sent.", "Next sent.", "Next ch."))
            compose.runOnIdle {
                captionLayouts.clear()
                AppLocale.language = AppLanguage.ZH
            }
            assertCaptions(listOf("上一章", "上一句", "下一句", "下一章"))
        } finally {
            compose.runOnUiThread {
                AppLocale.language = previousLanguage
                manager.release()
            }
        }
    }

    @Test fun readerMiniBarMovesAboveTheHudAndStopsInPlace() {
        val state = MutableStateFlow(paused)
        var hud by mutableStateOf(false)
        var openCount = 0
        var returnCount = 0
        compose.setContent {
            MyApplicationTheme {
                CompositionLocalProvider(LocalReduceMotion provides true) {
                    val playback by state.collectAsState()
                    Box(Modifier.fillMaxSize()) {
                        if (playback.chapter != null) {
                            ReaderListeningMiniBar(chapter.bookKey, book.title, null, playback.playing, state,
                                MaterialTheme.colorScheme.background, MaterialTheme.colorScheme.onBackground,
                                hudHeight = if (hud) 110.dp else 0.dp,
                                onToggle = { state.value = playback.copy(playing = !playback.playing) },
                                onSettings = { openCount++ },
                                onStop = { state.value = playback.stopped() },
                                onReturn = { returnCount++ },
                            )
                        }
                    }
                }
            }
        }
        val pill = compose.onNodeWithTag("reader_listening_mini_bar")
        val resting = pill.getUnclippedBoundsInRoot()
        compose.runOnIdle { hud = true }
        assertEquals(110f, (resting.bottom - pill.getUnclippedBoundsInRoot().bottom).value, .5f)
        compose.onNodeWithContentDescription("继续听书").performClick()
        compose.onNodeWithContentDescription("暂停").assertExists()
        compose.onNodeWithContentDescription("播放设置").performClick()
        compose.onNodeWithText("回到朗读").performClick()
        compose.runOnIdle { assertEquals(1, openCount); assertEquals(1, returnCount) }
        compose.onNodeWithContentDescription("停止听书").performClick()
        pill.assertDoesNotExist()
    }

    @Test fun readerMiniBarCollapsesExpandsAndUndoesPanelStopAtTheSameAnchor() {
        val manager = compose.runOnUiThread {
            TtsManager(compose.activity).apply {
                persistHistory = { false }
                play(chapter, 1, 1f, 1f)
                pause()
            }
        }
        try {
            compose.setContent {
                MyApplicationTheme {
                    CompositionLocalProvider(LocalReduceMotion provides true) {
                        Box(Modifier.fillMaxSize()) {
                            ReaderListeningMiniBar(chapter.bookKey, book.title, null, false, manager.state,
                                MaterialTheme.colorScheme.background, MaterialTheme.colorScheme.onBackground,
                                hudHeight = 0.dp, onToggle = { manager.toggleFromMiniPlayer(chapter.bookKey) },
                                onSettings = {}, onStop = manager::stop, onReturn = {}, manager = manager)
                        }
                    }
                }
            }
            val bar = compose.onNodeWithTag("reader_listening_mini_bar")
            val expanded = bar.getUnclippedBoundsInRoot()
            bar.performTouchInput { swipeLeft() }
            compose.onNodeWithContentDescription("展开听书控件").assertExists()
            val collapsed = bar.getUnclippedBoundsInRoot()
            assertTrue(collapsed.right - collapsed.left < expanded.right - expanded.left)
            compose.onNodeWithContentDescription("展开听书控件").performClick()
            compose.onNodeWithContentDescription("继续听书").assertExists()

            // The listening panel sends the same manager command directly.
            compose.runOnIdle { manager.stop() }
            val undo = compose.onNodeWithTag("listening_undo")
            undo.assertExists()
            val stopped = undo.getUnclippedBoundsInRoot()
            assertEquals(expanded.left.value, stopped.left.value, 1f)
            assertEquals(expanded.bottom.value - 2f, stopped.bottom.value, 1f)
            undo.performClick()
            bar.assertExists()
            compose.runOnIdle { assertEquals(1, manager.state.value.paragraph) }
        } finally {
            compose.runOnUiThread { manager.release() }
        }
    }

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
        assertFalse(dismissListeningPill(-164f, 640, 2f))
        assertTrue(dismissListeningPill(-205f, 640, 2f))
        assertTrue(dismissListeningPill(-40f, 640, 2f, -2300f))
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
