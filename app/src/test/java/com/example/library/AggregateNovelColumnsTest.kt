package com.example.library

import androidx.compose.ui.unit.dp
import org.junit.Assert.*
import org.junit.Test

class AggregateNovelColumnsTest {
    @Test fun phoneAndNarrowSplitNeverSqueezeHorizontalCardsIntoComicLanes() {
        for (tablet in listOf(true, false)) {
            for (width in listOf(0, 240, 320, 360, 393, 412, 480, 600, 680, 699)) {
                assertEquals("pane=$width, tablet=$tablet", 1,
                    aggregateTabletColumns(width.dp, novels = true, tablet = tablet))
            }
        }
    }

    @Test fun wideLandscapeAndTabletUseTheActualResultArea() {
        for (tablet in listOf(true, false)) {
            for (width in listOf(700, 760, 848, 1024, 1280)) {
                assertEquals(2, aggregateTabletColumns(width.dp, novels = true, tablet = tablet))
            }
        }
    }

    @Test fun largeFontsKeepTextRoomWithoutBanningWideLayouts() {
        assertEquals(1, novelResultColumns(700.dp, 1.5f))
        assertEquals(2, novelResultColumns(800.dp, 1.5f))
        assertEquals(1, novelResultColumns(848.dp, 2f))
        assertEquals(2, novelResultColumns(1024.dp, 2f))
        for (scale in listOf(1f, 1.3f, 1.6f, 2f)) {
            for (width in 320..1280 step 8) {
                val n = aggregateTabletColumns(width.dp, true, true, scale)
                assertEquals(novelResultColumns(width.dp, scale), n)
                if (n == 2) assertTrue((width - 44) / 2f - 128 >= 152 * scale)
            }
        }
    }

    @Test fun comicPreviewAndNovelJumpIndicesDoNotDependOnCardHeights() {
        assertEquals(2, aggregateTabletColumns(360.dp, false, false, 2f))
        assertEquals(4, aggregateTabletColumns(800.dp, false, true, 2f))
        assertEquals(aggregatePreviewCount(1), aggregatePreviewCount(2))
        val groups = listOf(
            LibraryUiState.AggregateGroup("a", "A", emptyList(), null, loading = true),
            LibraryUiState.AggregateGroup("b", "B", emptyList(), null),
        )
        for (columns in 1..2) {
            val offsets = aggregateHeaderOffsets(groups, emptyMap(), 1, aggregatePreviewCount(columns), AGGREGATE_LOADING_COUNT)
            assertEquals(2 + AGGREGATE_LOADING_COUNT, offsets[1])
        }
    }
}
