package com.example.ui.reader.listening

import org.junit.Assert.*
import org.junit.Test

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.unit.dp

class ListeningTokensTest {
    @Test fun contrastHoldsOnAllFiveReaderPapers() {
        val papers = listOf(0xFFFBF7EF to 0xFF2B2622, 0xFFF1E4C8 to 0xFF3B2E22,
            0xFFCCE8CF to 0xFF22352A, 0xFF1E1B18 to 0xFFCFC6B8, 0xFF000000 to 0xFFB8B2A8)
        papers.forEachIndexed { index, (background, foreground) ->
            val paper = Color(background)
            val ink = Color(foreground)
            val chrome = listeningChrome(paper, ink, Color(0xFF947534))
            val surface = chrome.surface.compositeOver(paper)
            assertTrue("control contrast for $paper", contrast(chrome.content.compositeOver(surface), surface) >= 4.5)
            assertTrue("highlight contrast for $paper", contrast(ink, chrome.band.compositeOver(paper)) >= 4.5)
            assertEquals(chrome.band.alpha * .30f, chrome.sentenceBand.alpha, .005f)
            if (index == papers.lastIndex) {
                assertEquals(0.dp, chrome.elevation)
                assertNotNull(chrome.innerHighlight)
            }
        }
    }

    private fun contrast(first: Color, second: Color): Float {
        val (a, b) = listOf(first.luminance(), second.luminance()).sorted()
        return (b + .05f) / (a + .05f)
    }
}
