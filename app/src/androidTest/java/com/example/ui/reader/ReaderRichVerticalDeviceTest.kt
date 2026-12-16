@file:OptIn(androidx.compose.animation.ExperimentalSharedTransitionApi::class)

package com.example.ui.reader

import android.content.ContextWrapper
import android.content.SharedPreferences
import android.net.Uri
import android.view.View
import android.view.ViewGroup
import android.webkit.WebView
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.Density
import androidx.room.Room
import com.example.R
import com.example.data.AppDatabase
import com.example.data.Book
import com.example.data.BookRepository
import com.example.data.BookTextStyle
import com.example.data.Bookmark
import com.example.data.Chapter
import com.example.data.EpubParser
import com.example.data.Highlight
import com.example.data.decodeBookSpans
import com.example.data.recoverArchivedEpubLayout
import com.example.data.PreferencesManager
import com.example.data.TtsManager
import com.example.ui.ReaderScreen
import com.example.ui.comic.ComicReaderTestActivity
import com.example.ui.components.LocalRenderQuality
import com.example.ui.components.RenderQuality
import com.example.ui.theme.MyApplicationTheme
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

class ReaderRichVerticalDeviceTest {
    @get:Rule val compose = createAndroidComposeRule<ComicReaderTestActivity>()

    @Test fun importToReaderUsesLocalFontPaperAndOriginalRubyCoordinates() {
        val context = compose.activity.applicationContext
        val epub = File.createTempFile("vertical-rich-", ".epub", context.cacheDir)
        val prefFile = epub.nameWithoutExtension
        val prefs = PreferencesManager(object : ContextWrapper(context) {
            override fun getSharedPreferences(name: String, mode: Int): SharedPreferences =
                context.getSharedPreferences(prefFile, mode)
        })
        val db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).build()
        val tts = TtsManager(context)
        val show = mutableStateOf(true)
        var installed: File? = null
        try {
            val passage = "在小小的書房裡，窗外的風輕輕地吹過樹梢。".repeat(200)
            ZipOutputStream(epub.outputStream()).use { zip ->
                fun entry(name: String, contents: String) {
                    zip.putNextEntry(ZipEntry(name))
                    zip.write(contents.toByteArray())
                    zip.closeEntry()
                }
                entry("mimetype", "application/epub+zip")
                entry("META-INF/container.xml", """<container><rootfiles><rootfile full-path="text/book.opf"/></rootfiles></container>""")
                entry("text/book.opf", """<package version="3.0"><metadata><title>小窗</title></metadata>
                    <manifest><item id="c" href="c.xhtml"/></manifest><spine><itemref idref="c"/></spine></package>""")
                entry("text/c.xhtml", """<html><body style="writing-mode:vertical-rl"><h1>第一章</h1>
                    <p style="text-align:center">第12年</p><blockquote>聽<ruby>風<rp>(</rp><rt>fēng</rt><rp>)</rp></ruby><b>聲音</b></blockquote>
                    <p style="text-align:right">作者</p><p>$passage</p></body></html>""")
            }
            val (book, chapters) = runBlocking {
                val repo = BookRepository(context, db.bookDao(), db)
                val saved = repo.importBookFromUri(Uri.fromFile(epub), "Vertical.epub").getOrThrow()
                saved to db.bookDao().getChaptersListForBook(saved.id)
            }
            val chapter = chapters.single()
            assertEquals("第一章", chapter.title)
            assertTrue(chapter.content.startsWith("第12年"))
            assertTrue(chapter.content.contains("聽風（fēng）聲音"))
            val font = runBlocking {
                context.resources.openRawResource(R.font.noto_serif_sc_variable).use {
                    installReaderFont(context, it, "vertical-probe")
                }
            }
            installed = font
            prefs.apply {
                setNovelWritingMode(book.id, "auto")
                fontFamilyIndex = 4
                customFontPath = font.absolutePath
                fontSize = 18f
                marginHorizontal = 31
                marginVertical = 19
                letterSpacingEm = .06f
                paragraphSpacingDp = 13f
                fontWeightValue = 500
                readerTheme = 3
                paperTextureStrength = 2
                paperBleedThrough = 1
                chineseConversion = 1
                showRuby = false
            }
            compose.setContent {
                if (show.value) MyApplicationTheme {
                    CompositionLocalProvider(
                        LocalRenderQuality provides RenderQuality.HIGH,
                        LocalDensity provides Density(LocalDensity.current.density, 1.25f),
                    ) {
                        ReaderScreen(
                            book = book, bookTitle = book.title, chapters = chapters,
                            readerLoading = false, loadedChapterIndices = setOf(0), readerLoadError = null,
                            onRetryLoad = {}, onEnsureChapterLoaded = { _, _ -> }, onBack = {},
                            onUpdateProgress = { _, _, _, _ -> }, prefs = prefs, ttsManager = tts,
                            highlights = emptyList(), bookmarks = emptyList(), onAddBookmark = { _, _, _, _, _ -> },
                            onDeleteBookmark = {}, onAddHighlight = { _, _, _, _, _ -> }, onDeleteHighlight = {},
                            searchResults = emptyList(), isSearching = false, onSearch = {}, onRecordTime = {},
                        )
                    }
                }
            }
            val logged = AtomicReference("waiting for reader")
            try {
                compose.waitUntil(25_000) {
                    val done = CountDownLatch(1)
                    compose.activity.runOnUiThread {
                        val view = compose.activity.window.decorView.readerWebView()
                        if (view == null) done.countDown()
                        else view.evaluateJavascript(inspect) { json ->
                            logged.set(json ?: "null")
                            done.countDown()
                        }
                    }
                    done.await(1500, TimeUnit.MILLISECONDS)
                    val result = runCatching { JSONObject(logged.get()) }.getOrNull()
                    result != null && checks.all { result.optBoolean(it) }
                }
            } catch (failure: Throwable) {
                throw AssertionError("Vertical WebView diagnostics: " + logged.get(), failure)
            }
        } finally {
            compose.runOnIdle { show.value = false }
            compose.waitForIdle()
            compose.runOnIdle { tts.release() }
            db.close()
            context.deleteSharedPreferences(prefFile)
            installed?.delete()
            epub.delete()
        }
    }

    @Test fun legacyFormattingRepairDoesNotRewriteExistingOffsets() {
        val context = compose.activity.applicationContext
        val epub = File.createTempFile("vertical-legacy-", ".epub", context.cacheDir)
        val prefFile = epub.nameWithoutExtension
        val isolated = object : ContextWrapper(context) {
            override fun getSharedPreferences(name: String, mode: Int): SharedPreferences =
                context.getSharedPreferences(prefFile, mode)
        }
        val db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).build()
        try {
            val body = """<html><body><h1>旧章</h1><p style="text-align:center"><ruby>江<rt>jiāng</rt></ruby>风</p>
                <p style="text-align:right">落款</p></body></html>"""
            ZipOutputStream(epub.outputStream()).use { zip ->
                fun entry(name: String, contents: String) {
                    zip.putNextEntry(ZipEntry(name))
                    zip.write(contents.toByteArray())
                    zip.closeEntry()
                }
                entry("META-INF/container.xml", """<container><rootfiles><rootfile full-path="text/book.opf"/></rootfiles></container>""")
                entry("text/book.opf", """<package><manifest><item id="c" href="c.xhtml"/></manifest>
                    <spine><itemref idref="c"/></spine></package>""")
                entry("text/c.xhtml", body)
            }
            val old = EpubParser.extractCleanTextFromHtml(body)
            val at = old.indexOf("落款")
            assertTrue(at > 0 && !old.contains("jiāng"))
            runBlocking {
                val dao = db.bookDao()
                val draft = Book(title = "旧书", filePath = epub.absolutePath, scrollOffset = at)
                val book = draft.copy(id = dao.insertBook(draft).toInt())
                dao.insertChapters(listOf(Chapter(bookId = book.id, chapterOrder = 0, title = "旧章", content = old)))
                dao.insertHighlight(Highlight(bookId = book.id, chapterIndex = 0, selectedText = "落款",
                    startOffset = at, endOffset = at + 2))
                dao.insertBookmark(Bookmark(bookId = book.id, chapterIndex = 0, scrollOffset = at, title = "旧章", snippet = "落款"))
                repeat(2) { recoverArchivedEpubLayout(isolated, book, dao) }
                val saved = dao.getChaptersListForBook(book.id).single()
                assertEquals(old, saved.content)
                val ranges = decodeBookSpans(saved.formatting)
                assertTrue(ranges.any { it.style and BookTextStyle.AlignCenter != 0 })
                assertTrue(ranges.any { it.style and BookTextStyle.AlignEnd != 0 && it.start == at })
                assertEquals(at, dao.getBookById(book.id)?.scrollOffset)
                assertEquals(at, dao.getBookmarksForBook(book.id).first().single().scrollOffset)
                val mark = dao.getHighlightsForBook(book.id).first().single()
                assertEquals("落款", saved.content.substring(mark.startOffset!!, mark.endOffset!!))
            }
        } finally {
            db.close()
            context.deleteSharedPreferences(prefFile)
            epub.delete()
        }
    }

    private fun View.readerWebView(): WebView? {
        if (this is WebView) return this
        if (this is ViewGroup) for (i in 0 until childCount) getChildAt(i).readerWebView()?.let { return it }
        return null
    }

    private val checks = listOf("font", "paper", "layout", "digits", "quote", "ruby", "selection", "anchor")
    private val inspect = """
        (() => {
          const root = document.getElementById('reader');
          if (!root || typeof locate !== 'function') return {};
          const css = getComputedStyle(root);
          const paras = [...root.querySelectorAll('p')];
          const right = root.querySelector('.end'), quote = root.querySelector('.quoted');
          const number = root.querySelector('.digits'), voice = [...root.querySelectorAll('[data-offset]')].find(s => s.textContent === '声音');
          if (!window.imagesChecked) {
            window.imagesChecked = ['/paper?t=3_2','/bleed?d=1&s=1'].map(url => {
              const img = new Image(); img.src = url; return img;
            });
          }
          let selection = false;
          if (voice) {
            const range = document.createRange();
            range.selectNodeContents(voice.firstChild);
            const selected = getSelection();
            selected.removeAllRanges(); selected.addRange(range);
            const result = readSelection();
            selection = result.start === 7 && result.end === 9 && selected.toString() === '声音';
            selected.removeAllRanges();
          }
          const target = +paras[3].dataset.start + 1536;
          locate(target);
          const anchor = currentOffset();
          return {
            font: [...document.fonts].some(f => f.family === 'ReaderFace' && f.status === 'loaded') &&
              css.fontFamily.includes('ReaderFace') && !document.documentElement.innerHTML.includes('vertical-probe'),
            paper: window.imagesChecked.every(i => i.naturalWidth > 0) && css.backgroundImage.includes('/paper') &&
              css.backgroundImage.includes('/bleed') && css.backgroundAttachment.includes('local'),
            layout: css.writingMode === 'vertical-rl' && css.paddingLeft === '31px' && parseFloat(css.paddingTop) >= 19 &&
              parseFloat(css.fontSize) > 18 && parseFloat(css.letterSpacing) > 1 && css.fontWeight === '465' &&
              getComputedStyle(paras[1]).marginBlockStart === '13px' &&
              getComputedStyle(paras[0]).textAlign === 'center' && right && getComputedStyle(right).textAlign === 'end',
            digits: !!number && number.textContent === '12' && getComputedStyle(number).textCombineUpright === 'all',
            quote: !!quote && getComputedStyle(quote).borderInlineStartWidth === '2px' && !!voice &&
              getComputedStyle(voice).fontStyle === 'normal' && getComputedStyle(voice).fontWeight === '700',
            ruby: !!quote && quote.textContent === '听风声音',
            selection, anchor: Math.abs(anchor-target) < 120 && Math.abs(root.scrollLeft)>20,
            pos: anchor, target, size:css.fontSize, weight:css.fontWeight, text:quote?.textContent,
            fontState:[...document.fonts].map(f=>f.status)
          };
        })()
    """.trimIndent()
}
