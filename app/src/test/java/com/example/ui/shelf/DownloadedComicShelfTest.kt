package com.example.ui.shelf

import com.example.data.Book
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class DownloadedComicShelfTest {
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
