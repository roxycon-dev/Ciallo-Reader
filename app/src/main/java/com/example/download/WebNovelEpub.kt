package com.example.download

import com.example.i18n.tr
import com.example.source.SourceResult
import com.example.source.impl.NovelPart
import com.example.source.impl.WebNovelSource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.ThreadLocalRandom
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * Resumable whole-book EPUB assembler for [WebNovelSource].
 * Any failed chapter aborts the export and removes the partial archive while preserving
 * verified chapters in [GuestNovelCheckpoint] for seamless resume.
 */
internal object WebNovelEpub {
    internal const val CHAPTER_CONCURRENCY = 4
    internal const val PRELOAD_WINDOW = 8
    internal const val CHAPTER_JITTER_MS = 40L

    private fun <T> value(result: SourceResult<T>): T = when (result) {
        is SourceResult.Success -> result.data
        is SourceResult.Error -> throw result.exception
    }

    private fun sanitizeXml(s: String): String = buildString(s.length) {
        for (ch in s) {
            if (ch == '\t' || ch == '\n' || ch == '\r' || ch >= ' ') append(ch)
        }
    }

    private fun xml(s: String) = sanitizeXml(s)
        .replace("&", "&amp;")
        .replace("<", "&lt;")
        .replace(">", "&gt;")
        .replace("\"", "&quot;")
        .replace("'", "&apos;")

    private fun hash(bytes: ByteArray) =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    suspend fun write(
        source: WebNovelSource,
        downloadUrl: String,
        target: File,
        progress: suspend (Int, Int) -> Unit,
    ) {
        val url = downloadUrl.toHttpUrl()
        val id = source.bookIdFromDownloadUrl(url)
        val book = value(source.getDetail(id))
        val toc = value(source.getChapters(id))
        require(toc.isNotEmpty()) { tr("源站目录为空") }
        val checkpoint = GuestNovelCheckpoint(target, source.id, downloadUrl, toc)
        val restored = checkpoint.completedChapters.coerceAtMost(toc.size)
        progress(restored, toc.size)
        val records = JSONArray()
        var complete = false
        try {
            coroutineScope {
                val pending = toc.indices.filter { !checkpoint.hasChapter(it) }
                val slots = arrayOfNulls<CompletableDeferred<List<NovelPart>>>(toc.size)
                pending.forEach { slots[it] = CompletableDeferred() }
                val queue = ArrayDeque(pending)
                val queueLock = Mutex()
                val window = Semaphore(PRELOAD_WINDOW.coerceAtLeast(1))
                repeat(minOf(CHAPTER_CONCURRENCY, pending.size)) {
                    launch(Dispatchers.IO) {
                        while (true) {
                            val index = queueLock.withLock { queue.removeFirstOrNull() } ?: return@launch
                            val slot = requireNotNull(slots[index])
                            window.acquire()
                            val parts = try {
                                currentCoroutineContext().ensureActive()
                                if (CHAPTER_JITTER_MS > 0) {
                                    delay(ThreadLocalRandom.current().nextLong(CHAPTER_JITTER_MS + 1))
                                }
                                source.readChapterParts(toc[index].id)
                            } catch (e: CancellationException) {
                                slot.cancel(e)
                                throw e
                            } catch (e: Throwable) {
                                slot.completeExceptionally(e)
                                return@launch
                            }
                            checkpoint.saveChapter(index, parts)
                            slot.complete(parts)
                        }
                    }
                }
                ZipOutputStream(target.outputStream().buffered()).use { zip ->
                    fun entry(name: String, bytes: ByteArray, stored: Boolean = false) {
                        val e = ZipEntry(name)
                        if (stored) {
                            e.method = ZipEntry.STORED
                            e.size = bytes.size.toLong()
                            e.compressedSize = e.size
                            e.crc = CRC32().apply { update(bytes) }.value
                        }
                        zip.putNextEntry(e)
                        zip.write(bytes)
                        zip.closeEntry()
                    }
                    fun text(name: String, value: String) = entry(name, value.toByteArray(Charsets.UTF_8))
                    entry("mimetype", "application/epub+zip".toByteArray(), true)
                    text(
                        "META-INF/container.xml",
                        """<?xml version="1.0" encoding="utf-8"?><container version="1.0" xmlns="urn:oasis:names:tc:opendocument:xmlns:container"><rootfiles><rootfile full-path="OEBPS/content.opf" media-type="application/oebps-package+xml"/></rootfiles></container>""",
                    )
                    for ((index, chapter) in toc.withIndex()) {
                        currentCoroutineContext().ensureActive()
                        val slot = slots[index]
                        val parts = when {
                            slot != null -> slot.await()
                            else -> checkpoint.chapter(index)
                                ?: source.readChapterParts(chapter.id).also { checkpoint.saveChapter(index, it) }
                        }
                        if (slot != null) window.release()
                        val body = StringBuilder()
                        for (part in parts) when (part) {
                            is NovelPart.Text -> body.append("<p>").append(xml(part.value)).append("</p>")
                            is NovelPart.Image -> Unit
                        }
                        text(
                            "OEBPS/chapter$index.xhtml",
                            """<?xml version="1.0" encoding="utf-8"?><html xmlns="http://www.w3.org/1999/xhtml"><head><title>${xml(chapter.title)}</title></head><body><h1>${xml(chapter.title)}</h1>$body</body></html>""",
                        )
                        val plain = parts.filterIsInstance<NovelPart.Text>().joinToString("\n\n") { it.value }
                        records.put(
                            JSONObject().put("url", chapter.id).put("title", chapter.title)
                                .put("textSha256", hash(plain.toByteArray(Charsets.UTF_8)))
                                .put("characters", plain.length)
                                .put("paragraphs", parts.count { it is NovelPart.Text })
                                .put("images", 0),
                        )
                        progress(maxOf(restored, index + 1), toc.size)
                    }
                    val nav = toc.mapIndexed { i, c ->
                        "<li><a href=\"chapter$i.xhtml\">${xml(c.title)}</a></li>"
                    }.joinToString("")
                    text(
                        "OEBPS/nav.xhtml",
                        """<?xml version="1.0" encoding="utf-8"?><html xmlns="http://www.w3.org/1999/xhtml" xmlns:epub="http://www.idpf.org/2007/ops"><head><title>目录</title></head><body><nav epub:type="toc"><ol>$nav</ol></nav></body></html>""",
                    )
                    val manifest = toc.indices.joinToString("") {
                        "<item id=\"c$it\" href=\"chapter$it.xhtml\" media-type=\"application/xhtml+xml\"/>"
                    }
                    val spine = toc.indices.joinToString("") { "<itemref idref=\"c$it\"/>" }
                    val modified = java.text.SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", java.util.Locale.US)
                        .apply { timeZone = java.util.TimeZone.getTimeZone("UTC") }
                        .format(java.util.Date())
                    text(
                        "OEBPS/content.opf",
                        """<?xml version="1.0" encoding="utf-8"?><package xmlns="http://www.idpf.org/2007/opf" version="3.0" unique-identifier="bookid"><metadata xmlns:dc="http://purl.org/dc/elements/1.1/"><dc:identifier id="bookid">${xml(source.id + ":" + id)}</dc:identifier><dc:title>${xml(book.title)}</dc:title><dc:creator>${xml(book.author)}</dc:creator><dc:language>zh</dc:language><meta property="dcterms:modified">$modified</meta></metadata><manifest><item id="nav" href="nav.xhtml" media-type="application/xhtml+xml" properties="nav"/>$manifest</manifest><spine>$spine</spine></package>""",
                    )
                    text(
                        "META-INF/ciallo-source.json",
                        JSONObject().put("sourceId", source.id).put("bookId", id)
                            .put("chapters", records).put("images", JSONArray()).put("complete", true).toString(),
                    )
                }
            }
            complete = true
        } catch (e: CancellationException) {
            throw e
        } finally {
            if (!complete) target.delete()
        }
    }
}
