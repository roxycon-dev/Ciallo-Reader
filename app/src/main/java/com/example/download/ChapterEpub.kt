package com.example.download

import android.graphics.BitmapFactory
import com.example.i18n.tr
import com.example.source.ComicChapter
import com.example.source.ComicSource
import com.example.source.DownloadChapterOrder
import com.example.source.SearchBook
import com.example.source.SourceResult
import com.example.source.impl.NovelPart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.supervisorScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * Fetch a bounded sliding window. Only the consumer touches the ZIP. A later failure waits
 * for the earlier results, so the worker sees the real source error and keeps the saved prefix.
 * Removing each Deferred also releases its result instead of retaining a whole novel in memory.
 */
internal suspend fun <I, O> List<I>.consumeInOrder(
    window: Int,
    permits: Semaphore,
    fetch: suspend (Int, I) -> O,
    consume: suspend (Int, I, O) -> Unit,
) = supervisorScope {
    require(window > 0)
    val pending = ArrayDeque<Deferred<O>>()
    var next = 0
    fun fill() {
        while (next < size && pending.size < window) {
            val index = next++
            pending.addLast(async(Dispatchers.IO) {
                permits.withPermit {
                    currentCoroutineContext().ensureActive()
                    fetch(index, this@consumeInOrder[index])
                }
            })
        }
    }
    fill()
    forEachIndexed { index, item ->
        currentCoroutineContext().ensureActive()
        val value = pending.removeFirst().await()
        fill()
        consume(index, item, value)
    }
}

internal fun <T> SourceResult<T>.downloadValue(): T = when (this) {
    is SourceResult.Success -> data
    is SourceResult.Error -> throw exception
}

internal fun com.example.source.NovelChapterContent.asNovelParts(): List<NovelPart> =
    blocks.ifEmpty { com.example.source.novelTextBlocks(text) }.mapNotNull { block ->
        when {
            !block.imageUrl.isNullOrBlank() -> NovelPart.Image(block.imageUrl)
            block.text.isNotBlank() -> NovelPart.Text(block.text, block.isHeading)
            else -> null
        }
    }

/** All chapter-based sources use one checkpoint, one ordering decision and one EPUB writer. */
internal object ChapterEpub {
    const val CONCURRENCY = 6
    const val WINDOW = 12
    // OkHttp's dispatcher does not limit synchronous execute() calls. Share the cap across books.
    private val gates = java.util.concurrent.ConcurrentHashMap<String, Semaphore>()

    private fun xml(s: String) = buildString(s.length) {
        for (ch in s) when (ch) {
            '&' -> append("&amp;")
            '<' -> append("&lt;")
            '>' -> append("&gt;")
            '"' -> append("&quot;")
            '\'' -> append("&apos;")
            else -> if (ch == '\t' || ch == '\n' || ch == '\r' || ch >= ' ') append(ch)
        }
    }

    private fun image(bytes: ByteArray): GuestNovelCheckpoint.Image {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        require(bounds.outWidth > 0 && bounds.outHeight > 0) { tr("插图损坏，未生成缺图电子书") }
        val mime = bounds.outMimeType ?: when {
            bytes.size >= 8 && bytes.take(4) == listOf(0x89.toByte(), 0x50.toByte(), 0x4E.toByte(), 0x47.toByte()) -> "image/png"
            bytes.size >= 3 && bytes[0] == 0xff.toByte() && bytes[1] == 0xd8.toByte() -> "image/jpeg"
            bytes.size >= 6 && String(bytes, 0, 3, Charsets.US_ASCII) == "GIF" -> "image/gif"
            bytes.size >= 12 && String(bytes, 8, 4, Charsets.US_ASCII) == "WEBP" -> "image/webp"
            else -> error(tr("插图格式无法识别"))
        }
        val extension = when (mime) {
            "image/jpeg" -> "jpg"
            "image/png" -> "png"
            "image/gif" -> "gif"
            "image/webp" -> "webp"
            else -> error(tr("插图格式不受支持"))
        }
        return GuestNovelCheckpoint.Image(bytes, mime, extension)
    }

    suspend fun write(
        source: ComicSource,
        id: String,
        downloadUrl: String,
        target: File,
        pending: NovelDownloadStore.Pending?,
        progress: suspend (Int, Int) -> Unit,
        fetch: suspend (String) -> List<NovelPart>,
        illustration: (suspend (String, String) -> ByteArray)? = null,
        verifyCatalog: Boolean = true,
        largeVolumes: Boolean = false,
    ) {
        val snapshot = pending?.takeIf { it.book.id == id && it.book.sourceId == source.id }
        val book = snapshot?.book ?: source.getDetail(id).downloadValue()
        suspend fun catalog(): List<ComicChapter> {
            val chapters = source.getChapters(id).downloadValue()
            require(chapters.isNotEmpty()) { tr("源站目录为空") }
            return if (snapshot?.byNumber == true) {
                DownloadChapterOrder.sort(chapters, ComicChapter::title, ComicChapter::volume)
            } else chapters
        }
        val directory = catalog()
        val previous = snapshot?.previous?.let { NovelArchive.open(it, source.id, id) }
        previous.use {
            val selected = snapshot?.chapterIds
            val required = previous?.ids.orEmpty()
            val toc = if (selected == null) directory else directory.filter {
                it.id in required || (it.id in selected && !it.external)
            }
            val ids = toc.mapTo(hashSetOf()) { it.id }
            require(ids.isNotEmpty() && ids.size == toc.size && ids.containsAll(required) &&
                (selected == null || ids.containsAll(selected))) { "目录已变化，请刷新目录后重试，书架原书已保留" }
            val written = mutableListOf<ComicChapter>()
            val firstFailure = java.util.concurrent.atomic.AtomicReference<Exception?>()
            fun skip(chapter: ComicChapter, e: Exception) {
                val contentIssue = e is IllegalArgumentException || e is IllegalStateException ||
                    e is com.example.source.SourceException.ParseError ||
                    (e is com.example.source.SourceException.NetworkError &&
                        Regex("HTTP (404|410)").containsMatchIn(e.message.orEmpty()))
                if (!contentIssue || snapshot?.keepReadable != true || chapter.id in required ||
                    e is kotlinx.coroutines.CancellationException) throw e
                firstFailure.compareAndSet(null, e)
            }
            val checkpoint = GuestNovelCheckpoint(target, source.id, downloadUrl, toc)
            val restored = checkpoint.completedChapters.coerceAtMost(toc.size)
            // Leave authenticated APIs at four. Plain HTML sources benefit from a deeper window
            // while a slow, multi-page chapter is blocking the sequential ZIP writer.
            val parallelism = when (source) {
                is com.example.source.impl.WebNovelSource -> CONCURRENCY
                is com.example.source.impl.PublicNovelSource -> CONCURRENCY
                is com.example.source.impl.AliceSwSource -> 2
                else -> 4
            }
            val permits = gates.getOrPut(source.id) { Semaphore(parallelism) }
            val records = JSONArray()
            val assets = linkedMapOf<String, Pair<String, String>>()
            val imageRecords = JSONArray()
            var complete = false
            try {
                progress(restored, toc.size)
                ZipOutputStream(target.outputStream().buffered(64 * 1024)).use { zip ->
                    fun entry(name: String, bytes: ByteArray, stored: Boolean = false) {
                        val item = ZipEntry(name)
                        if (stored) {
                            item.method = ZipEntry.STORED
                            item.size = bytes.size.toLong()
                            item.compressedSize = item.size
                            item.crc = CRC32().apply { update(bytes) }.value
                        }
                        zip.putNextEntry(item)
                        zip.write(bytes)
                        zip.closeEntry()
                    }
                    fun text(name: String, value: String) = entry(name, value.toByteArray(Charsets.UTF_8))

                    zip.setLevel(java.util.zip.Deflater.BEST_SPEED)
                    entry("mimetype", "application/epub+zip".toByteArray(), true)
                    text("META-INF/container.xml", """<?xml version="1.0" encoding="utf-8"?><container version="1.0" xmlns="urn:oasis:names:tc:opendocument:xmlns:container"><rootfiles><rootfile full-path="OEBPS/content.opf" media-type="application/oebps-package+xml"/></rootfiles></container>""")
                    toc.consumeInOrder(if (largeVolumes) 2 else WINDOW, permits, fetch = { index, chapter ->
                        val cached = if (checkpoint.hasChapter(index)) checkpoint.chapter(index) else null
                        cached ?: previous?.chapter(chapter.id) ?: run {
                            val parts = try {
                                fetchNovelChapter(index, chapter, fetch, source)
                            } catch (e: Exception) {
                                currentCoroutineContext().ensureActive()
                                skip(chapter, e)
                                return@consumeInOrder null
                            }
                            checkpoint.saveChapter(index, parts)
                            parts
                        }
                    }) { index, chapter, parts ->
                        if (parts == null) {
                            progress(maxOf(restored, index + 1), toc.size)
                            return@consumeInOrder
                        }
                        val images = parts.filterIsInstance<NovelPart.Image>()
                        val needed = images.map { it.url }.distinct().filterNot(assets::containsKey)
                        if (needed.isNotEmpty()) {
                            val load = requireNotNull(illustration) { tr("插图地址不可用") }
                            var unavailable = false
                            needed.consumeInOrder(2, permits, fetch = { _, url ->
                                checkpoint.image(url) ?: run {
                                    val img = try {
                                        image(previous?.image(url) ?: load(chapter.id, url))
                                    } catch (e: Exception) {
                                        currentCoroutineContext().ensureActive()
                                        skip(chapter, e)
                                        return@run null
                                    }
                                    checkpoint.saveImage(url, img)
                                    img
                                }
                            }) imageResult@{ _, url, img ->
                                if (img == null) {
                                    unavailable = true
                                    return@imageResult
                                }
                                val path = "Images/${assets.size}.${img.extension}"
                                entry("OEBPS/$path", img.bytes, stored = true)
                                imageRecords.put(JSONObject().put("url", url).put("path", path).put("sha256", downloadSha256(img.bytes)))
                                assets[url] = path to img.mime
                            }
                            if (unavailable) {
                                progress(maxOf(restored, index + 1), toc.size)
                                return@consumeInOrder
                            }
                        }
                        val body = buildString {
                            for (part in parts) when (part) {
                                is NovelPart.Text -> {
                                    val tag = if (part.isHeading) "h2" else "p"
                                    append('<').append(tag).append('>').append(xml(part.value)).append("</").append(tag).append('>')
                                }
                                is NovelPart.Image -> append("<p><img src=\"").append(assets.getValue(part.url).first).append("\" alt=\"插图\"/></p>")
                            }
                        }
                        val title = xml(chapter.title)
                        val number = written.size
                        written += chapter
                        text("OEBPS/chapter$number.xhtml", """<?xml version="1.0" encoding="utf-8"?><html xmlns="http://www.w3.org/1999/xhtml"><head><title>$title</title></head><body><h1>$title</h1>$body</body></html>""")
                        val plain = parts.filterIsInstance<NovelPart.Text>().joinToString("\n\n") { it.value }
                        records.put(JSONObject().put("url", chapter.id).put("title", chapter.title)
                            .put("textSha256", downloadSha256(plain.toByteArray(Charsets.UTF_8))).put("characters", plain.length)
                            .put("paragraphs", parts.size - images.size).put("images", images.size))
                        progress(maxOf(restored, index + 1), toc.size)
                    }
                    if (written.isEmpty() || (firstFailure.get() != null && written.size == required.size)) {
                        throw firstFailure.get() ?: IllegalStateException("未获得可保存的章节")
                    }
                    // The in-app worker uses the initial snapshot. A new chapter published during
                    // the download can be added later without invalidating the whole transfer.
                    if (verifyCatalog && snapshot?.keepReadable != true) {
                        val latest = catalog()
                        require(toc.size == latest.size && toc.indices.all { toc[it].id == latest[it].id && toc[it].title == latest[it].title }) {
                            tr("下载期间源站目录变化，请重试；未导入旧目录的残缺书籍")
                        }
                    }
                    writeIndex(::text, book, id, written, assets)
                    text("META-INF/ciallo-source.json", JSONObject().put("sourceId", source.id).put("bookId", id)
                        .put("chapters", records).put("images", imageRecords)
                        .put("missingCount", toc.size - written.size)
                        .put("complete", written.size == directory.size).toString())
                }
                complete = true
            } finally {
                if (!complete) target.delete()
            }
        }
    }

    private suspend fun fetchNovelChapter(
        index: Int, chapter: ComicChapter, fetch: suspend (String) -> List<NovelPart>, source: ComicSource,
    ): List<NovelPart> {
        // Retry only the affected entry. Permanent failures must not be cached as successful.
        repeat(3) { attempt ->
            try {
                val parts = if (attempt == 0) fetch(chapter.id) else {
                    source.getChapterContent(chapter.id).downloadValue().asNovelParts()
                }
                com.example.source.impl.validateParts(parts)
                require(parts.any { it is NovelPart.Image || it is NovelPart.Text && it.value.isNotBlank() }) {
                    "源站章节为空"
                }
                require(parts.none { it is NovelPart.Text && it.value.length < 100 &&
                    com.example.source.hasMissingNovelContent(it.value) }) { "源站未返回可读正文" }
                return parts
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                currentCoroutineContext().ensureActive()
                if (e is com.example.source.SourceException.LoginRequired ||
                    e is com.example.source.SourceException.LoginError) throw e
                val reason = e.message.orEmpty()
                // Network retries belong to the transport. Only retry incomplete chapter content here.
                val transient = listOf("正在获取中", "未返回可读正文", "分页链接不连续", "章节为空", "大量缺字", "未找到章节正文", "未返回可读章节")
                    .any(reason::contains)
                if (!transient || attempt == 2) {
                    if (e is java.io.IOException || e is com.example.source.SourceException.NetworkError) throw e
                    throw IllegalStateException("目录第 ${index + 1} 项「${chapter.title.take(28)}」：$reason", e)
                }
                kotlinx.coroutines.delay(300L * (attempt + 1))
            }
        }
        error("章节重试失败")
    }

    private fun writeIndex(
        text: (String, String) -> Unit, book: SearchBook, id: String, toc: List<ComicChapter>,
        assets: Map<String, Pair<String, String>>,
    ) {
        val nav = toc.mapIndexed { i, c -> "<li><a href=\"chapter$i.xhtml\">${xml(c.title)}</a></li>" }.joinToString("")
        text("OEBPS/nav.xhtml", """<?xml version="1.0" encoding="utf-8"?><html xmlns="http://www.w3.org/1999/xhtml" xmlns:epub="http://www.idpf.org/2007/ops"><head><title>目录</title></head><body><nav epub:type="toc"><ol>$nav</ol></nav></body></html>""")
        val manifest = toc.indices.joinToString("") { "<item id=\"c$it\" href=\"chapter$it.xhtml\" media-type=\"application/xhtml+xml\"/>" } +
            assets.values.mapIndexed { i, pair -> "<item id=\"img$i\" href=\"${pair.first}\" media-type=\"${pair.second}\"/>" }.joinToString("")
        val spine = toc.indices.joinToString("") { "<itemref idref=\"c$it\"/>" }
        val modified = java.text.SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", java.util.Locale.US)
            .apply { timeZone = java.util.TimeZone.getTimeZone("UTC") }.format(java.util.Date())
        text("OEBPS/content.opf", """<?xml version="1.0" encoding="utf-8"?><package xmlns="http://www.idpf.org/2007/opf" version="3.0" unique-identifier="bookid"><metadata xmlns:dc="http://purl.org/dc/elements/1.1/"><dc:identifier id="bookid">${xml(book.sourceId + ":" + id)}</dc:identifier><dc:title>${xml(book.title)}</dc:title><dc:creator>${xml(book.author)}</dc:creator><dc:language>zh</dc:language><meta property="dcterms:modified">$modified</meta></metadata><manifest><item id="nav" href="nav.xhtml" media-type="application/xhtml+xml" properties="nav"/>$manifest</manifest><spine>$spine</spine></package>""")
    }
}
