package com.example.ui

import com.example.data.Book
import com.example.data.CategoryEntity
import com.example.data.DEFAULT_CATEGORY
import org.junit.Assert.*
import org.junit.Test

class HomeScreenSelectionTest {
    private val locked = CategoryEntity(1, "private", isProtected = true)
    private val empty = CategoryEntity(2, "empty")
    private val ready = CategoryEntity(3, "ready")
    private val tabs = listOf(locked, empty, ready)
    private val books = listOf(Book(title = "visible", filePath = "", category = ready.name))

    @Test fun coldOrResubscribedShelfRecoversFromEmptyMissingOrLockedTab() {
        for (id in listOf(0, 1, 2, 42, null)) {
            assertNull(resolveShelf(emptyList(), id, null, emptyList(), setOf("private")))
            assertEquals(ready, resolveShelf(tabs, id, null, books, setOf("private")))
        }
    }

    @Test fun explicitEmptySelectionAndValidSavedTabAreRespected() {
        assertEquals(empty, resolveShelf(tabs, 2, 2, books, setOf("private")))
        assertEquals(ready, resolveShelf(tabs, 3, null, books, setOf("private")))
        val default = CategoryEntity(99, DEFAULT_CATEGORY)
        assertEquals(default, resolveShelf(tabs + default, 0, null,
            books + books.single().copy(category = DEFAULT_CATEGORY), setOf("private")))
        assertEquals(locked, resolveShelf(tabs, 1, null, emptyList(), setOf("private")))
    }
}
