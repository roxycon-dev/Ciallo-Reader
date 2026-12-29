package com.example.ui

import com.example.i18n.tr

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import com.example.comments.NovelCommentRepository
import com.example.data.Book
import com.example.data.Chapter
import com.example.data.ReadingSession
import com.example.ui.cover.CoverSource
import com.example.ui.cover.LocalBookCoverEditor
import com.example.ui.cover.artworkSource
import com.example.data.CoverTarget
import com.example.ui.comic.ComicPageRef
import com.example.ui.comic.ComicReaderCore
import com.example.ui.reader.ComicReaderCommentHost
import com.example.ui.reader.ReaderCommentBook
import com.example.ui.reader.ReaderCommentChapter

/**
 * 本地漫画阅读页（升级版）：
 * 由统一阅读引擎 [ComicReaderCore] 驱动 —— 单页/双页/条漫/无缝滚动/磁吸、
 * 三方向、缩放手势、裁边/拆页/合页、画质增强、滤镜、背景/场景、自动阅读、
 * 预设与每漫画独立配置、进度缩略图目录、连续阅读上一本/下一本。
 */
@androidx.compose.animation.ExperimentalSharedTransitionApi
@Composable
fun ComicReaderScreen(
    book: Book?,
    chapters: List<Chapter>,
    onBack: () -> Unit,
    onUpdateProgress: (bookId: Int, pageIndex: Int, scrollOffset: Int, isFinished: Boolean) -> Unit,
    onRecordTime: (seconds: Long) -> Unit,
    onSessionEnd: (ReadingSession) -> Unit = {},
    /** 书架全部书籍（用于连续阅读：上一本 / 下一本） */
    libraryBooks: List<Book> = emptyList(),
    onOpenBook: ((Book) -> Unit)? = null,
    /**
     * 神回上下文（null = 该书不启用神回）。
     * 本地漫画没有"话"的概念（一章 = 一页），因此整本视为一话：
     * bookId = "local_<bookId>"，chapterId = 书籍主键。
     */
    godContext: com.example.god.GodMomentContext? = null,
    /** 仅由当前路由为同系列、同分类且授权的相邻话提供名称，独立漫画不泄露书名。 */
    chapterLabel: (Book) -> String? = { null },
    /** 神回保存成功回调（弹出 Toast / Snackbar） */
    onGodMomentSaved: ((com.example.god.GodMomentEntity) -> Unit)? = null,
    commentRepository: NovelCommentRepository? = null,
    bookAuthor: String = "",
    nativeChapterId: String? = null,
) {
    if (book == null || chapters.isEmpty()) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black),
            contentAlignment = Alignment.Center
        ) {
            Text(tr("未找到漫画内容"), color = Color.White)
        }
        return
    }

    // 阅读计时：只在 App 前台 + 屏幕亮着时累计
    ReadingTimerEffect(
        bookId = book.id,
        bookTitle = book.title,
        onFlush = { seconds -> onRecordTime(seconds) },
        onSessionEnd = { session -> onSessionEnd(session) }
    )

    val pages = remember(chapters) {
        chapters.map { ComicPageRef.Local(id = "b${it.bookId}_c${it.id}", path = it.content) }
    }
    val initialPage = remember(book.id) {
        book.currentChapterIndex.coerceIn(0, (pages.size - 1).coerceAtLeast(0))
    }
    // 当前读到的页：神回封面默认选中它
    var currentPageIndex by remember(book.id) { mutableIntStateOf(initialPage) }

    /* ── 神回：工具栏入口 → 打开当前话窗口 ── */
    val godPages = remember(pages) {
        pages.map { ref ->
            com.example.god.GodPageRef(
                id = ref.id,
                source = when (ref) {
                    is ComicPageRef.Local -> ref.path
                    is ComicPageRef.Remote -> ref.url
                },
                remote = ref is ComicPageRef.Remote,
                headers = (ref as? ComicPageRef.Remote)?.headers ?: emptyMap(),
            )
        }
    }
    val godBinding = com.example.god.rememberGodMomentBinding(
        ctx = godContext,
        pages = godPages,
        currentPage = { currentPageIndex },
    )

    val context = androidx.compose.ui.platform.LocalContext.current
    val editor = LocalBookCoverEditor.current
    val target = CoverTarget.Shelf(book)
    val series = !book.sourceId.isNullOrBlank() && !book.comicId.isNullOrBlank()
    val (prevBook, nextBook) = remember(book.id, book.category, book.categoryMemberships, libraryBooks) {
        val byNumber = series && com.example.source.DownloadChapterOrder.byNumber(
            context, book.sourceId.orEmpty(), book.comicId.orEmpty()
        )
        com.example.ui.shelf.localComicNeighbours(book, libraryBooks, byNumber)
    }

    // 引擎每次翻页已保存真实进度；无需 dispose 兜底（旧兜底会用过期 initialPage 覆盖进度）

    val chapterTitle = if (series) chapterLabel(book) ?: book.title else null
    val commentBook = ReaderCommentBook(
        "local_${book.id}", book.comicWorkTitle?.takeIf { it.isNotBlank() } ?: book.title,
        bookAuthor.ifBlank { book.author.takeUnless { it == "未知作者" }.orEmpty() }, book.sourceId, book.comicId,
    )
    val commentChapter = ReaderCommentChapter(
        book.comicChapterIndex ?: 0, book.comicChapterTitle ?: chapterTitle ?: book.title, "",
        nativeChapterId ?: book.comicChapterId,
    )
    ComicReaderCommentHost(commentRepository, commentBook, commentChapter) { onComments, commentCount ->
        ComicReaderCore(
            pages = pages,
            title = book.title,
            chapterTitle = chapterTitle,
            bookKey = "local_${book.id}",
            initialPage = initialPage,
            toc = emptyList(),
            currentChapterIndex = -1,
            onJumpToChapter = null,
            onPrevChapter = prevBook?.let { pb -> { onOpenBook?.invoke(pb) } },
            onNextChapter = nextBook?.let { nb -> { onOpenBook?.invoke(nb) } },
            chapterNavLabel = if (series) "话" else "本",
            previousChapterTitle = prevBook?.let(chapterLabel),
            nextChapterTitle = nextBook?.let(chapterLabel),
            synchronousChapterSelection = true,
            onPageChanged = { raw, isFinished ->
                currentPageIndex = raw
                onUpdateProgress(book.id, raw, 0, isFinished)
            },
            onExit = onBack,
            onGodMoment = godBinding.onOpenCurrent,
            onComments = onComments,
            commentCount = commentCount,
            onPageCover = if (book.id > 0 && editor.canOpen(target)) ({ raw ->
                val page = chapters.getOrNull(raw)
                if (page != null && page.bookId == book.id && editor.canOpen(target)) {
                    editor.open(target, CoverSource.image { edge ->
                        artworkSource(context.filesDir, book, page.content)?.read?.invoke(context, edge)
                    })
                }
            }) else null,
        )
    }

    com.example.god.GodMomentHost(
        binding = godBinding,
        ctx = godContext,
        onSaved = { entity -> onGodMomentSaved?.invoke(entity) },
    )
}
