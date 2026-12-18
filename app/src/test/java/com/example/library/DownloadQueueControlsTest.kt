package com.example.library

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.example.download.DownloadQueueAction
import com.example.download.DownloadQueueResult
import com.example.download.DownloadStatus
import com.example.download.applyDownloadQueueAction
import com.example.ui.feedback.LocalReduceMotion
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class DownloadQueueControlsTest {
    @get:Rule val compose = createComposeRule()

    @Test fun mixedQueueOffersIndependentAccessibleActionsAndBusyStateAtLargeText() {
        val feedback = mutableStateOf(DownloadQueueFeedback())
        val counts = mutableStateOf(2 to 3)
        val operations = mutableListOf<DownloadQueueAction>()
        compose.setContent {
            val density = LocalDensity.current.density
            CompositionLocalProvider(LocalReduceMotion provides true, LocalDensity provides Density(density, 1.45f)) {
                MaterialTheme {
                    Box(Modifier.width(320.dp)) {
                        DownloadQueueControls(counts.value.first, counts.value.second, feedback.value, {
                            operations += it
                            feedback.value = DownloadQueueFeedback(applying = it)
                        })
                    }
                }
            }
        }
        val pause = compose.onNodeWithTag("download_pause_all")
        val resume = compose.onNodeWithTag("download_resume_all")
        pause.assertIsDisplayed().assertIsEnabled()
        resume.assertIsDisplayed().assertIsEnabled()
        assertTrue(pause.fetchSemanticsNode().boundsInRoot.right <= resume.fetchSemanticsNode().boundsInRoot.left ||
            pause.fetchSemanticsNode().boundsInRoot.bottom <= resume.fetchSemanticsNode().boundsInRoot.top)
        pause.performClick()
        pause.assertIsNotEnabled()
        resume.assertIsNotEnabled()
        compose.onNodeWithText("正在暂停下载…").assertIsDisplayed()
        compose.runOnIdle {
            counts.value = 0 to 5
            feedback.value = DownloadQueueFeedback(finished = DownloadQueueAction.Pause, outcome = DownloadQueueResult(changed = 2))
        }
        compose.onNodeWithText("下载已暂停，进度已保留").assertIsDisplayed()
        pause.assertIsNotEnabled()
        resume.assertIsEnabled().performClick()
        assertEquals(listOf(DownloadQueueAction.Pause, DownloadQueueAction.Resume), operations)
        compose.onNodeWithText("正在恢复下载…").assertIsDisplayed()
    }

    @Test fun standardMotionKeepsBothSummaryStatesOnlyDuringCrossfade() {
        val feedback = mutableStateOf(DownloadQueueFeedback())
        val counts = mutableStateOf(2 to 1)
        compose.setContent {
            CompositionLocalProvider(LocalReduceMotion provides false) {
                MaterialTheme { DownloadQueueControls(counts.value.first, counts.value.second, feedback.value, {}) }
            }
        }
        val before = compose.onNodeWithText("进行中 2", substring = true, useUnmergedTree = true)
        val after = compose.onNodeWithText("下载已暂停，进度已保留", useUnmergedTree = true)
        before.assertIsDisplayed()
        after.assertDoesNotExist()
        compose.mainClock.autoAdvance = false
        try {
            compose.runOnUiThread {
                counts.value = 0 to 3
                feedback.value = DownloadQueueFeedback(finished = DownloadQueueAction.Pause,
                    outcome = DownloadQueueResult(changed = 2))
                androidx.compose.runtime.snapshots.Snapshot.sendApplyNotifications()
            }
            repeat(4) { compose.mainClock.advanceTimeByFrame(); compose.waitForIdle() }
            before.assertExists()
            after.assertExists(compose.onRoot(useUnmergedTree = true).printToString())
            repeat(14) { compose.mainClock.advanceTimeByFrame(); compose.waitForIdle() }
            before.assertDoesNotExist()
            after.assertIsDisplayed()
        } finally {
            compose.mainClock.autoAdvance = true
        }
    }

    @Test fun protectedQueueWorkDropsOutWhenGrantsNarrow() = runBlocking {
        val source = "fixture"
        val protected = com.example.data.CategoryEntity(2, "protected", true)
        val ordinary = com.example.data.CategoryEntity(1, com.example.data.DEFAULT_CATEGORY)
        val book = com.example.data.Book(id = 3, title = "Locked copy", filePath = "/fixture/locked",
            category = protected.name, categoryMemberships = setOf(protected), sourceId = source, comicId = "work")
        val allowed = LibraryPublication(listOf(book), listOf(ordinary, protected), true, setOf(protected.id))
        val relocked = LibraryPublication(listOf(book), listOf(ordinary, protected), true, emptySet())
        val sameWork = com.example.download.DownloadTaskEntity(
            com.example.download.DownloadManager.taskId(source, "work"), source, "Locked", "", null,
            "https://fixture.invalid", "txt", DownloadStatus.PAUSED, filePath = "/fixture/alternate",
        )
        val byPath = sameWork.copy(id = com.example.download.DownloadManager.taskId(source, "other"), filePath = book.filePath)
        val publicTask = byPath.copy(id = com.example.download.DownloadManager.taskId(source, "public"), filePath = "/fixture/public")
        val comic = com.example.source.SearchBook("work", source, "Locked comic", "")
        assertTrue(allowed.allows(sameWork))
        assertTrue(allowed.allows(byPath))
        assertTrue(allowed.allows(comic))
        assertFalse(relocked.allows(sameWork))
        assertFalse(relocked.allows(byPath))
        assertFalse(relocked.allows(comic))
        val resumed = mutableListOf<String>()
        val records = listOf(sameWork, byPath, publicTask).associateBy { it.id }
        val results = applyDownloadQueueAction(records.keys) { id ->
            val record = records.getValue(id)
            if (!allowed.allows(record) || !relocked.allows(record)) false
            else true.also { resumed += id }
        }
        assertEquals(listOf(publicTask.id), resumed)
        assertEquals(DownloadQueueResult(changed = 1), results)
    }

    @Test fun onlyDurableActiveAndPausedStatusesQualifyAndPartialErrorsDoNotShortCircuit() = runBlocking {
        assertEquals(setOf(DownloadStatus.PENDING, DownloadStatus.DOWNLOADING),
            DownloadStatus.entries.filterTo(hashSetOf(), DownloadQueueAction.Pause::accepts))
        assertEquals(setOf(DownloadStatus.PAUSED),
            DownloadStatus.entries.filterTo(hashSetOf(), DownloadQueueAction.Resume::accepts))
        val visited = mutableListOf<String>()
        val result = applyDownloadQueueAction(linkedSetOf("first", "failed", "no-longer-eligible", "last")) {
            visited += it
            when (it) {
                "failed" -> throw IllegalStateException("synthetic worker API error")
                "no-longer-eligible" -> false
                else -> true
            }
        }
        assertEquals(listOf("first", "failed", "no-longer-eligible", "last"), visited)
        assertEquals(DownloadQueueResult(2, 1), result)
        val cancelled = runCatching {
            applyDownloadQueueAction(setOf("first", "second")) { throw CancellationException("test") }
        }.exceptionOrNull()
        assertTrue(cancelled is CancellationException)
    }
}
