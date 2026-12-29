package com.example.comments

import androidx.compose.runtime.Composable
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.sp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.example.ui.reader.CommentHitTarget
import com.example.ui.reader.CommentRevealHistory
import com.example.ui.RenderSinglePage
import com.example.ui.comic.ComicReaderTestActivity
import com.example.ui.pageturn.PageCurlReaderContainer
import com.example.ui.pageturn.PageTurnContainer
import com.example.ui.pageturn.PageTurnType
import com.example.ui.reader.NovelPaper
import com.example.ui.reader.ReaderCommentBadgeHits
import com.example.ui.reader.ReaderCommentOverlay
import com.example.ui.reader.ReaderChapterComments
import com.example.ui.reader.chapterCommentParagraphs
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w411dp-h891dp")
class ReaderCommentBadgeGestureTest {
    @get:Rule val compose = createAndroidComposeRule<ComicReaderTestActivity>()

    @Test fun slideBadgeOpensParagraphWithoutTurningOrTogglingChrome() = verifyBadgeTap(curl = false)

    @Test fun curlBadgeOpensCurrentParagraphThroughPreviewLayers() = verifyBadgeTap(curl = true)

    private fun verifyBadgeTap(curl: Boolean) {
        val text = "The paragraph ends here."
        val ink = Color.Black
        val paper = NovelPaper(Color.White, null, 0f, 0f, null, null, false)
        val data = ReaderChapterComments(chapterCommentParagraphs(text), ChapterCommentUiBundle(
            paragraphs = mapOf(0 to ResolvedParagraphComments(0, 12, emptyList(), listOf(0..2))),
        ))
        val registry = ReaderCommentBadgeHits()
        val opened = mutableListOf<CommentHitTarget>()
        val history = CommentRevealHistory()
        lateinit var coordinates: LayoutCoordinates
        var turned = 0
        var menu = 0
        val badgeTap: (Offset) -> Boolean = { at ->
            registry.hitTest(at)?.let { opened.add(it) } ?: false
        }
        compose.setContent {
            val page: @Composable (Boolean, Int) -> Unit = { active, chapter ->
                RenderSinglePage(
                    pageIndex = 0, pageText = text, opening = null, paper = paper,
                    contentWidthPx = 300f, maxImageHeightPx = 800f, onImageClick = {},
                    bodyStyle = TextStyle(color = ink, fontSize = 16.sp, lineHeight = 24.sp),
                    marginHorizontal = 20, registerImageHit = active, interactive = active,
                    comments = ReaderCommentOverlay(chapter, data, true, true, true, registry, history, { opened.add(it) }),
                )
            }
            if (curl) {
                PageCurlReaderContainer(
                    currentContent = { page(true, 1) }, nextContent = { page(false, 2) }, prevContent = { page(false, 0) },
                    onNextPage = { turned++ }, onPrevPage = { turned++ }, onClickCenter = { menu++ },
                    menuVisible = false, onBadgeTapAt = badgeTap,
                    modifier = Modifier.testTag("page").onGloballyPositioned { coordinates = it },
                )
            } else {
                PageTurnContainer(
                    pageTurnMode = PageTurnType.SLIDE.id,
                    currentContent = { page(true, 1) }, nextContent = { page(false, 2) }, prevContent = { page(false, 0) },
                    onNextPage = { turned++ }, onPrevPage = { turned++ }, onClickCenter = { menu++ },
                    onClickLeft = { turned++ }, onClickRight = { turned++ }, onBadgeTapAt = badgeTap,
                    modifier = Modifier.testTag("page").onGloballyPositioned { coordinates = it },
                )
            }
        }
        var point = Offset.Zero
        compose.runOnIdle {
            point = (0 until 175 step 3).asSequence().flatMap { y ->
                (0 until coordinates.size.width step 3).asSequence().map { x -> Offset(x.toFloat(), y.toFloat()) }
            }.first { registry.hitTest(coordinates.localToWindow(it)) is CommentHitTarget.Paragraph }
        }
        compose.onNodeWithTag("page").performTouchInput { click(point) }
        compose.runOnIdle {
            assertEquals(1, opened.single().chapter)
            assertEquals(0, opened.single().paragraphIndex)
            assertEquals(0, turned)
            assertEquals(0, menu)
        }
    }
}
