package com.example.ui

import com.example.data.*
import com.example.data.favorite.favoriteKey
import com.example.library.LibraryPublication
import com.example.source.SearchBook
import com.example.ui.cover.EditorGrants
import com.example.ui.shelf.downloadedComicShelfEntries
import com.example.ui.shelf.localComicNeighbours
import java.io.File
import org.junit.Assert.*
import org.junit.Test

class CategoryPrivacyTest {
    private val open = CategoryEntity(2, "public")
    private val privateA = CategoryEntity(3, "hidden A", true)
    private val privateB = CategoryEntity(4, "hidden B", true)
    private val categories = listOf(CategoryEntity(1, DEFAULT_CATEGORY), open, privateA, privateB)
    private val publicBook = Book(id = 40, title = "same", filePath = File("one").absolutePath,
        category = open.name, categoryMemberships = setOf(open), contentType = "COMIC", sourceId = "s", comicId = "w")
    private val mixed = publicBook.copy(id = 41, filePath = File("two").absolutePath,
        categoryMemberships = setOf(open, privateA, privateB))
    private val both = setOf(privateA.id, privateB.id)

    @Test fun primaryPublicDoesNotPublishAnyCopyOnlineAndAllGrantsAreRequired() {
        val key = favoriteKey("s", "w")
        val index = PublicationIndex.build(listOf(publicBook, mixed), categories, listOf(key))!!
        for (ids in listOf(emptySet(), setOf(open.id), setOf(privateA.id), setOf(privateB.id), both)) {
            val expected = ids == both
            assertEquals(expected, index.allowsLocal(mixed.id, true, ids))
            assertEquals(expected, index.allowsOnline(key, ids))
            assertEquals(expected, EditorGrants(true, categories, emptySet(), ids, false).canRead(mixed))
            assertEquals(expected, LibraryPublication(listOf(publicBook, mixed), categories, true, ids)
                .allows(SearchBook("w", "s", "same", "author")))
            assertTrue(index.allowsLocal(publicBook.id, true, ids))
        }
        assertFalse(index.allowsOnline(key, both, favoritesLocked = true))
        assertTrue(mixed.inaccessible(setOf(privateB.name)))
        assertFalse(mixed.sameShelfMembership(publicBook))
    }

    @Test fun unknownStaleOrAmbiguousMembershipNeverInheritsAnUnlock() {
        val policy = ShelfMembershipAccess(categories)
        assertFalse(policy.allows(mixed.copy(categoryMemberships = emptySet()), both))
        assertFalse(policy.allows(mixed.copy(categoryMemberships = setOf(open, privateA.copy(id = 88))), both))
        assertFalse(policy.allows(mixed.copy(categoryMemberships = setOf(open, privateA.copy(name = "old"))), both))
        assertFalse(policy.allows(mixed.copy(category = "absent"), both))
        assertFalse(ShelfMembershipAccess(categories + privateB.copy(id = 10)).allows(mixed, both))
        assertFalse(ShelfMembershipAccess(categories + privateB.copy(name = "duplicate")).allows(mixed, both))
        assertFalse(ShelfMembershipAccess(categories - privateB).allows(mixed, both))
        assertFalse(policy.allows(publicBook, protectedNames = setOf(open.name)))
        val lockedDefault = ShelfMembershipAccess(listOf(CategoryEntity(1, DEFAULT_CATEGORY, true)))
        val defaultBook = publicBook.copy(category = DEFAULT_CATEGORY, categoryMemberships = emptySet())
        assertFalse(lockedDefault.allows(defaultBook))
        assertTrue(lockedDefault.allows(defaultBook, setOf(1)))
    }

    @Test fun equalTitlesAndPrimaryCategoriesCannotMergeChaptersOrSelectPrivateArtwork() {
        val chapters = listOf(publicBook, mixed.copy(customCoverUri = "private-image"))
        val groups = downloadedComicShelfEntries(chapters)
        assertEquals(2, groups.size)
        assertEquals(1, groups.first().card.totalChapters)
        assertNull(groups.first().card.customCoverUri)
        assertEquals(null to null, localComicNeighbours(publicBook, chapters, false))
        val record = ReadingRecord(1, publicBook.id, "same", "2026-01-01", 9L)
        val records = listOf(record, record.copy(id = 2, bookId = mixed.id), record.copy(id = 3, bookId = null))
        val sessions = records.map { ReadingSession(it.id.toLong(), it.bookId, it.bookTitle, it.dateStr, 0, 9000, 9, 0) }
        val index = PublicationIndex.build(chapters, categories, emptyList())
        val visible = publicStatistics(chapters, records, sessions, categories, index, false)
        assertEquals(listOf(publicBook), visible.books)
        assertEquals(listOf(record), visible.records)
        assertEquals(listOf(sessions.first()), visible.sessions)
        assertTrue(publicStatistics(chapters, records, sessions, categories, null, false).books.isEmpty())
        val plate = ReadingPlate(0, record.dateStr, record.dateStr, 0, listOf(9L), 1, false)
        assertEquals(listOf(publicBook.id), plateCoverChoices(plate, records, chapters, categories, false).map { it.bookId })
    }

    @Test fun fileListingRequiresEveryOwnerToBePublic() {
        val policy = ShelfMembershipAccess(categories)
        val file = File(publicBook.filePath)
        val owners = listOf(publicBook, mixed)
        assertTrue(storageFileGrant("downloads", owners, policy)(file))
        assertFalse(storageFileGrant("downloads", owners, policy)(File(mixed.filePath)))
        assertFalse(storageFileGrant("downloads", listOf(publicBook, mixed.copy(filePath = file.path)), policy)(file))
        assertFalse(storageFileGrant("downloads", owners, policy)(File("unlinked")))
    }
}
