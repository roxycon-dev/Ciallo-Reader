package com.example.ui.reader

import android.app.Application
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.comments.*
import com.example.ui.RenderSinglePage
import com.example.ui.rememberChapterPages
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.util.concurrent.atomic.AtomicReference

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w400dp-h800dp-160dpi", application = Application::class)
class PaginationDeterminismTest {
    @get:Rule val compose = createComposeRule()

    @Test fun chapterBreaksAndRenderedLineBreaksAreIdenticalWithComments() {
        val sentence = "春风穿过长长的回廊，窗外的树叶正在轻轻摇晃。"
        val chapter = List(4) { sentence.repeat(18) }.joinToString("\n\n")
        val style = TextStyle(color = Color.Black, fontSize = 18.sp, lineHeight = 30.sp)
        val paper = NovelPaper(Color.White, null, 0f, 0f, null, null, false)
        val enabled = mutableStateOf(false)
        val index = chapterCommentParagraphs(chapter)
        val span = QuoteSpan(sentence.indices, CommentHeat.BLAZING, "quote", 35, sentence)
        val bundle = ChapterCommentUiBundle(paragraphs = mapOf(0 to ResolvedParagraphComments(
            0, 35, emptyList(), spans = listOf(span), kind = AnchorKind.QUOTE)))
        val overlay = ReaderCommentOverlay(0, ReaderChapterComments(index, bundle), true, true, true,
            ReaderCommentBadgeHits(), CommentRevealHistory(), {})
        val breaks = AtomicReference(emptyList<Int>())
        compose.setContent {
            val pages = rememberChapterPages(chapter, 276, 200, style, 0, false)
            SideEffect { breaks.set(pages.runningFold(0) { offset, page -> offset + page.length }) }
            if (pages.isNotEmpty()) Box(Modifier.size(300.dp, 232.dp)) {
                RenderSinglePage(0, pages.first(), null, paper, 276f, 200f, {}, style,
                    12, pages = pages, comments = overlay.takeIf { enabled.value }, registerImageHit = true)
            }
        }
        compose.waitUntil(10_000) { breaks.get().size > 2 }
        fun lines(): List<Pair<androidx.compose.ui.text.AnnotatedString, List<Int>>> {
            val layouts = mutableListOf<TextLayoutResult>()
            compose.onNode(hasGetTextLayoutResult(), useUnmergedTree = true)
                .performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
            return layouts.first().let { listOf(it.layoutInput.text to List(it.lineCount) { line -> it.getLineEnd(line) }) }
        }
        val first = breaks.get()
        val original = lines()
        compose.runOnIdle { enabled.value = true }
        compose.waitForIdle()
        assertEquals(first, breaks.get())
        assertEquals(original, lines())
    }

    @Test fun footerChipPreservesFolioHeightAndHitsItsTouchTarget() {
        val shown = mutableStateOf(false)
        val binding = CommentSourceBinding("local", "weread", "微信读书", "book", "Example")
        val summary = ChapterCommentSummary("weread", "微信读书", "book", "chapter", chapterCommentCount = 12)
        val load = ReaderCommentLoad(false).apply {
            comments = ReaderChapterComments(chapterCommentParagraphs("body"),
                ChapterCommentUiBundle(summary, binding = binding))
        }
        var height = 0
        var taps = 0
        compose.setContent {
            ReaderFolio("1/3", Color.Black, { .1f }, Modifier.fillMaxWidth().onSizeChanged { height = it.height },
                chapterComments = if (shown.value) {{ ChapterCommentFooter(load, Color.Black, compact = true) { taps++ } }}
                    else null)
        }
        val before = compose.runOnIdle { height.also { shown.value = true } }
        val chip = compose.onNode(hasText("章评 12") and hasClickAction()).assertIsDisplayed()
        val bounds = chip.getUnclippedBoundsInRoot()
        assertTrue(bounds.bottom - bounds.top >= 44.dp)
        chip.performTouchInput { click() }
        compose.runOnIdle { assertEquals(before, height); assertEquals(1, taps) }
    }

    private fun hasGetTextLayoutResult() = SemanticsMatcher.keyIsDefined(SemanticsActions.GetTextLayoutResult)
}
