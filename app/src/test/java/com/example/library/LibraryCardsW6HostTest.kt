package com.example.library

import com.example.download.DownloadState
import org.junit.Assert.*
import org.junit.Test

class LibraryCardsW6HostTest {
    @Test fun idleAndFinishedEntriesNeverLeaveAnEmptyBanner() {
        assertNull(libraryTransferSummary(listOf(DownloadState.Idle, DownloadState.Success("fixture")),
            emptySet(), mapOf("stale" to .5f)))
    }

    @Test fun onlyTheDisplayedTaskSuppliesTheRail() {
        val active = DownloadState.Downloading(60, 80, .75f)
        val summary = requireNotNull(libraryTransferSummary(
            listOf(DownloadState.Error("fixture"), DownloadState.Idle, active, DownloadState.Success("done")),
            setOf("part"), mapOf("part" to .3f)))
        assertEquals(3, summary.count)
        assertSame(active, summary.task)
        assertEquals(.75f, requireNotNull(summary.progress), 0f)
        val comic = requireNotNull(libraryTransferSummary(
            listOf(DownloadState.Paused(80, 100)), setOf("part"), mapOf("other" to .95f, "part" to .3f)))
        assertNull(comic.task)
        assertEquals(.3f, requireNotNull(comic.progress), 0f)
    }

    @Test fun absentLengthsAndBadSamplesAreNeverAFalseZeroPercent() {
        assertNull(DownloadState.Pending.libraryProgress())
        assertNull(DownloadState.Downloading(40L, -1L, 0f).libraryProgress())
        assertNull(DownloadState.Paused(40L, 0L).libraryProgress())
        assertNull(libraryTransferSummary(emptyList(), setOf("part"), mapOf("part" to Float.NaN))?.progress)
        assertEquals(.25f, requireNotNull(DownloadState.Downloading(5, 20, Float.NaN).libraryProgress()), 0f)
        assertEquals(.25f, requireNotNull(DownloadState.Downloading(5, 20, 0f).libraryProgress()), 0f)
        assertEquals(.45f, requireNotNull(DownloadState.Downloading(0, -1, .45f).libraryProgress()), 0f)
    }

    @Test fun pausedProgressUsesBytesAndStaysInsideTheRing() {
        assertEquals(.5f, requireNotNull(DownloadState.Paused(Long.MAX_VALUE / 2, Long.MAX_VALUE).libraryProgress()), .0001f)
        assertEquals(1f, requireNotNull(DownloadState.Paused(150, 100).libraryProgress()), 0f)
        assertEquals(0f, requireNotNull(DownloadState.Paused(-2, 160).libraryProgress()), 0f)
        assertEquals(1f, requireNotNull(DownloadState.Downloading(150, 100, 1.5f).libraryProgress()), 0f)
    }
}
