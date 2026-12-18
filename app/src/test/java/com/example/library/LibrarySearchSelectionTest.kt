package com.example.library

import org.junit.Assert.*
import org.junit.Test

class LibrarySearchSelectionTest {
    @Test fun stableIdsRoundTrip() {
        val values = listOf(
            LibrarySearchSelection.Aggregate("comic"),
            LibrarySearchSelection.Aggregate("novel"),
            LibrarySearchSelection.Single("comic", "js_aimanhua"),
            LibrarySearchSelection.Single("novel", "local:provider:23"),
        )
        for (choice in values) assertEquals(choice, LibrarySearchSelection.decode(choice.encode()))
    }

    @Test fun malformedAndMissingChoicesDoNotInventASource() {
        for (input in listOf(null, "", "source:manga:js_aimanhua", "source:novel:", "source:novel: ", "aggregate:novel:extra", "zlibrary")) {
            assertNull(input, LibrarySearchSelection.decode(input))
        }
    }
}
