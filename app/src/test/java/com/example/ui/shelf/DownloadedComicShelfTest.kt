package com.example.ui.shelf

import com.example.data.Book
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class DownloadedComicShelfTest {
    @Test
    fun shelfAggregationMatchesOriginalWithMixedSizesAndMetadata() {
        val rng = kotlin.random.Random(51941)
        repeat(160) { n ->
            val books = List(n * 4) { idx ->
                chapter(idx + 1, "Chapter ${idx + 1}").copy(
                    category = if (rng.nextBoolean()) "Private" else "Public",
                    sourceId = listOf(null, "", "a", "b", "a")[rng.nextInt(5)],
                    comicId = listOf(null, " ", "one", "one", "two")[rng.nextInt(5)],
                    comicWorkTitle = listOf(null, " ", "Work A", "Work B")[rng.nextInt(4)],
                    comicChapterIndex = listOf(null, -1, 0, 0, Int.MAX_VALUE)[rng.nextInt(5)],
                    coverUri = listOf(null, " ", "cover-$idx")[rng.nextInt(3)],
                    isCoverValid = rng.nextBoolean(),
                    isFinished = rng.nextBoolean(),
                    lastReadTime = rng.nextLong(-20, 20),
                    contentType = if (rng.nextInt(5) == 0) "NOVEL" else "COMIC",
                )
            }.shuffled(rng)
            val expected = originalEntries(books)
            val actual = downloadedComicShelfEntries(books)
            assertEquals(expected, actual)
            val originalIndex = buildMap {
                expected.forEach { entry -> entry.chapters.forEach { put(it.id, entry.card) } }
            }
            assertEquals(
                books.map { originalIndex[it.id] ?: it }.distinctBy { it.id },
                downloadedComicShelfCards(books, actual),
            )
        }
    }

    @Test
    fun downloadedChaptersFormOneCardAndOpenInNumericOrder() {
        val books = listOf(
            chapter(1, "第119章"),
            chapter(2, "第11章").copy(isFinished = true),
            chapter(3, "Chapter 11.5"),
            chapter(4, "第2章"),
            chapter(5, "番外 10"),
            chapter(6, "番外 2"),
        )
        val entry = downloadedComicShelfEntries(books.reversed()).single()

        assertEquals("漫画名", entry.card.title)
        assertEquals(1, entry.card.id)
        assertEquals(6, entry.card.totalChapters)
        assertEquals(1, entry.card.currentChapterIndex)
        assertEquals(6L, entry.card.lastReadTime)
        assertFalse(entry.card.isFinished)
        assertEquals(listOf(4, 2, 3, 1, 6, 5), entry.orderedChapters().map { it.id })
    }

    @Test
    fun sameTitleAcrossSourcesAndCategoriesKeepsSeparateChapterLists() {
        val books = listOf(
            chapter(1, "第1章"),
            chapter(2, "第2章").copy(category = "Private"),
            chapter(3, "第1章").copy(sourceId = "another-source"),
            chapter(4, "第1章").copy(comicId = "another-comic"),
            chapter(5, "第2章").copy(sourceId = null, comicId = null),
            chapter(6, "第1章").copy(contentType = "NOVEL"),
        )
        assertEquals(listOf(listOf(1), listOf(2), listOf(3), listOf(4)),
            downloadedComicShelfEntries(books).map { entry -> entry.chapters.map { it.id } })
    }

    @Test
    fun volumesDecimalsWidthVariantsAndMultipartChaptersSortByReadingOrder() {
        val books = listOf(
            chapter(1, "第２卷 第1章"),
            chapter(2, "Vol. 1 - Ch. 11.25"),
            chapter(3, "第一卷 第十一章（下）"),
            chapter(4, "第一卷 第十一章（上）"),
            chapter(5, "Vol. 1 Chapter 11.5"),
            chapter(6, "Vol. 1 · 2_序幕"),
            chapter(7, "第一卷 公告"),
            chapter(8, "番外 2"),
            chapter(9, "第1章"),
        )
        val entry = downloadedComicShelfEntries(books).single()
        assertEquals(listOf(9, 6, 4, 3, 2, 5, 7, 1, 8), entry.orderedChapters().map { it.id })
    }

    @Test
    fun bookshelfTitleSortComparesNumericRunsAndNormalizesWidth() {
        val books = listOf(
            chapter(4, "第119章"),
            chapter(3, "第11章"),
            chapter(2, "第１０章"),
            chapter(1, "第2章"),
        )
        assertEquals(listOf(1, 2, 3, 4), sortShelfBooksByTitle(books).map { it.id })
    }

    @Test
    fun sourceOrderSurvivesReverseCompletionAndOptionalNumberSortKeepsExtrasAndVolumes() {
        val titles = listOf("序", "第10话", "插曲", "第2话", "第3话", "第1话")
        val books = titles.mapIndexed { index, title ->
            chapter(6 - index, "截断").copy(comicChapterIndex = index, comicChapterTitle = title,
                comicWorkTitle = "书 · 名", comicVolume = if (index < 4) "上" else "下",
                coverUri = "file://$index", isCoverValid = true)
        }
        val entry = downloadedComicShelfEntries(books.reversed()).single()
        assertEquals("书 · 名", entry.card.title)
        assertEquals("file://0", entry.card.coverUri)
        assertEquals(titles, entry.orderedChapters().map(entry::chapterTitle))
        assertEquals(listOf("序", "第2话", "插曲", "第10话", "第1话", "第3话"),
            entry.orderedChapters(true).map(entry::chapterTitle))
        assertEquals(titles, entry.orderedChapters().map(entry::chapterTitle))
    }

    @Test fun nextChapterUsesTheDisplayedOrderEvenAfterTheReadingTimestampsChange() {
        val first = chapter(3, "第2话").copy(comicChapterIndex = 0)
        val second = chapter(1, "第1话").copy(comicChapterIndex = 1, lastReadTime = 999L)
        val third = chapter(2, "第3话").copy(comicChapterIndex = 2)
        val books = listOf(third, first, second, chapter(4, "第1话").copy(category = "locked"),
            chapter(5, "其它").copy(comicId = "different"))
        assertEquals(first to third, localComicNeighbours(second, books, false))
        assertEquals(null to first, localComicNeighbours(second, books, true))
        assertEquals(second to third, localComicNeighbours(first, books, true))
        assertEquals(second to null, localComicNeighbours(third, books, false))
    }

    @Test fun continueReadingPrefersActualProgressOverTheLastWorkerToFinish() {
        val first = chapter(3, "第2话").copy(comicChapterIndex = 0, addedTime = 3)
        val second = chapter(1, "第1话").copy(comicChapterIndex = 1, addedTime = 1)
        val last = chapter(4, "第3话").copy(comicChapterIndex = 2, addedTime = 4)
        fun series(middle: Book) = downloadedComicShelfEntries(listOf(last, middle, first)).single()
        assertEquals(first, series(second).readingTarget(false))
        assertEquals(second, series(second).readingTarget(true))
        val read = second.copy(lastReadTime = 2, currentChapterIndex = 5)
        assertEquals(read, series(read).readingTarget(false))
        assertEquals(last, series(read.copy(isFinished = true)).readingTarget(false))
        assertEquals(first, series(read.copy(isFinished = true)).readingTarget(true))
    }

    @Test fun workKeepsTheNewestCustomVersionAndItsIndependentOriginal() {
        val first = chapter(1, "第1话").copy(coverUri = "original", isCoverValid = true, comicChapterIndex = 0)
        val older = chapter(6, "第2话").copy(customCoverUri = "older", addedTime = 10, lastReadTime = 999)
        val tied = chapter(2, "第3话").copy(customCoverUri = "other", addedTime = 20)
        val newest = chapter(3, "第4话").copy(customCoverUri = "new", addedTime = 20)
        val blank = chapter(4, "第5话").copy(customCoverUri = " ", addedTime = 30)
        val hidden = chapter(5, "第6话").copy(category = "Private", customCoverUri = "hidden", addedTime = 40)
        val books = listOf(first, older, newest, tied, blank, hidden)
        for (rows in listOf(books, books.reversed())) {
            val entries = downloadedComicShelfEntries(rows)
            val cards = downloadedComicShelfCards(rows, entries)
            val card = cards.single { it.id == first.id }
            assertEquals(2, cards.size)
            assertEquals("new", card.effectiveCoverUri)
            assertEquals("original", card.coverUri)
            assertEquals("original", card.copy(customCoverUri = null).effectiveCoverUri)
            assertEquals("hidden", cards.single { it.id == hidden.id }.effectiveCoverUri)
        }
    }

    @Test fun workWithoutAnyBuiltInCoverUsesCustomArtFromAnotherChapter() {
        val first = chapter(1, "第1话")
        val painted = chapter(2, "第2话").copy(customCoverUri = "custom")
        val local = painted.copy(id = 3, sourceId = null, customCoverUri = "local")
        val books = listOf(first, painted, local)
        val cards = downloadedComicShelfCards(books, downloadedComicShelfEntries(books))
        assertEquals("custom", cards.first().effectiveCoverUri)
        assertEquals(true, cards.first().isCoverValid)
        assertEquals(local, cards.last())
        assertFalse(first.hasCustomCover)
    }

    private fun chapter(id: Int, title: String) = Book(
        id = id,
        title = "漫画名 · $title",
        filePath = "comics_$id",
        contentType = "COMIC",
        sourceId = "source",
        comicId = "series",
        lastReadTime = id.toLong(),
    )
}

private fun originalEntries(books: List<Book>): List<DownloadedComicShelfEntry> =
    books.asSequence()
        .mapNotNull { book ->
            val sourceId = book.sourceId
            val comicId = book.comicId
            if (book.isComic && !sourceId.isNullOrBlank() && !comicId.isNullOrBlank()) {
                DownloadedComicShelfKey(book.category, sourceId, comicId) to book
            } else null
        }
        .groupBy({ it.first }, { it.second })
        .map { (key, chapters) ->
            val representative = chapters.minBy { it.id }
            val cover = chapters.asSequence().filter { it.isCoverValid && !it.coverUri.isNullOrBlank() }
                .minWithOrNull(compareBy<Book> { it.comicChapterIndex ?: Int.MAX_VALUE }.thenBy { it.id }) ?: representative
            val card = representative.copy(
                title = chapters.firstNotNullOfOrNull { it.comicWorkTitle?.takeIf(String::isNotBlank) }
                    ?: representative.title.substringBefore(" · "),
                coverUri = cover.coverUri,
                totalChapters = chapters.size,
                currentChapterIndex = chapters.count { it.isFinished },
                isFinished = chapters.all { it.isFinished },
                lastReadTime = chapters.maxOf { it.lastReadTime },
                isCoverValid = cover.isCoverValid,
            )
            DownloadedComicShelfEntry(key, card, chapters)
        }
