package com.example.ui.reader

import com.example.data.BookTextSpan
import com.example.data.BookTextStyle
import com.example.data.Highlight
import com.example.data.spokenParagraphs
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test

class ReaderTypesettingFlowTest {
    @OptIn(ExperimentalCoroutinesApi::class)
    @Test fun rapidChangesPublishOneCompleteLayoutAndResetCannotBeUndoneByOldTimers() = runTest {
        val writes = mutableListOf<ReaderTypesetting>()
        val editor = ReaderTypeEditor(ReaderTypesetting(), this) { _, next -> writes += next }
        repeat(12) { n ->
            editor.edit(deferred = true) { copy(horizontal = 15 + n) }
            assertEquals(15 + n, editor.draft.horizontal)
            advanceTimeBy(8)
        }
        editor.edit(deferred = true) { copy(tracking = .07f) }
        advanceTimeBy(109)
        assertTrue(writes.isEmpty())
        assertEquals(22, editor.applied.horizontal)
        advanceTimeBy(1)
        runCurrent()
        assertEquals(listOf(ReaderTypesetting(horizontal = 26, tracking = .07f)), writes)
        editor.edit(deferred = true) { copy(leading = 2.4f) }
        editor.edit { ReadingPreset.Paper.applyTo(this) }
        advanceTimeBy(200)
        assertEquals(2, writes.size)
        assertEquals(18.5f, editor.applied.size, 0f)
        assertEquals(1.75f, editor.applied.leading, 0f)
        assertEquals("18.5", readerSizeLabel(editor.applied.size))
        editor.edit(deferred = true) { copy(vertical = 34) }
        editor.flush()
        editor.flush()
        assertEquals(3, writes.size)
        assertEquals(34, writes.last().vertical)
    }

    @Test fun legacyPositionSearchSpeechAndAnnotationSurviveHiddenRubyAndIndentChanges() {
        val original = "  渡口 \n\n\t髮與發（fā）不同。\n\n\u3000 船已經開了。  "
        val ruby = original.indexOf("（")
        val spans = listOf(BookTextSpan(ruby, ruby + "（fā）".length, BookTextStyle.Ruby))
        val before = ReaderTextCoordinates(original, true, spans, showRuby = true)
        val after = ReaderTextCoordinates(original, false, spans, showRuby = false, chineseConversion = 1)
        val legacy = original.split('\n').joinToString("\n") { if (it.isBlank()) it else "　　$it" }
        val cursor = ReaderTextCursor(legacy.indexOf("船"))
        val old = cursor.Bound(before)
        old.adopt()
        assertEquals(before.formatted.indexOf("船"), old.display())
        assertEquals(legacy.indexOf("船"), old.forStorage())
        val changed = cursor.Bound(after)
        changed.adopt()
        assertEquals(after.formatted.indexOf("船"), changed.display())
        assertEquals(original.indexOf("船"), changed.forStorage())
        val speech = spokenParagraphs(after.formatted)
        assertEquals(3, speech.size)
        assertEquals(changed.display(), speech[2].start)
        val hit = requireNotNull(readerSearchMatch(original, "發", 0, after)).start
        assertTrue(hit > after.formatted.indexOf('发'))
        assertEquals(original.indexOf("發"), after.raw(hit))
        assertNull(readerSearchMatch(original, "fā", 0, after))
        val rawStart = after.raw(hit)
        val rawEnd = after.raw(hit + 1, endExclusive = true)
        assertEquals("發", original.substring(rawStart, rawEnd))
        assertEquals("不同", original.substring(after.raw(hit + 1), after.raw(hit + 3, endExclusive = true)))
        val selected = Highlight(1, 1, 0, "發", "", startOffset = rawStart, endOffset = rawEnd)
        val mark = requireNotNull(selected.toReaderMark(original, after))
        assertEquals(hit to hit + 1, mark.start to mark.end)
        cursor.restore(0)
        assertEquals(0, old.display())
        cursor.restore(Int.MAX_VALUE)
        assertEquals(Int.MAX_VALUE, changed.forStorage())
    }

    @Test fun singleCharacterSearchUsesItsActualContextualChineseGlyph() {
        val text = "  头发与发明"
        val layout = ReaderTextCoordinates(text, indent = true, chineseConversion = 2)
        val hair = requireNotNull(readerSearchMatch(text, "发", 0, layout))
        val invention = requireNotNull(readerSearchMatch(text, "发", 1, layout))
        assertEquals("髮", hair.visible)
        assertEquals("發", invention.visible)
        assertEquals(text.indexOf('发'), layout.raw(hair.start))
        assertEquals(text.lastIndexOf('发'), layout.raw(invention.start))
    }

    @Test fun presetChangesAreLimitedToTheRequestedTypesettingFields() {
        val prior = ReaderTypesetting(family = 4, conversion = 2, ruby = false, vertical = 23, autoSpace = false)
        val book = ReadingPreset.Paper.applyTo(prior)
        assertEquals(prior.copy(family = 1, size = 18.5f, leading = 1.75f, horizontal = 22, paragraph = 8f), book)
        assertEquals(prior.copy(size = 17f, leading = 1.55f, horizontal = 18, paragraph = 4f),
            ReadingPreset.Compact.applyTo(prior))
        assertEquals(prior.copy(size = 22f, leading = 1.85f, horizontal = 20, paragraph = 10f, weight = 450),
            ReadingPreset.Large.applyTo(prior))
    }
}
