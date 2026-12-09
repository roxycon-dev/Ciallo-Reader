package com.example.download

import android.graphics.BitmapFactory
import com.example.source.SourceException
import com.example.source.SourceResult
import com.example.source.impl.CopyMangaNovelSource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** 拷贝漫画轻小说没有整本文件，逐卷抓取 TXT 与插图后本地打包 EPUB。 */
internal object CopyMangaNovelEpub {
    private fun <T> value(result: SourceResult<T>): T = when (result) {
        is SourceResult.Success -> result.data
        is SourceResult.Error -> throw result.exception
    }

    private fun xml(value: String): String = value.replace("&", "&amp;")
        .replace("<", "&lt;").replace(">", "&gt;")
        .replace("\"", "&quot;").replace("'", "&apos;")

    private fun hash(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    suspend fun write(
        source: CopyMangaNovelSource,
        downloadUrl: String,
        target: File,
        progress: suspend (Int, Int) -> Unit,
    ) {
        val url = downloadUrl.toHttpUrl()
        require(url.fragment == CopyMangaNovelSource.EPUB_MARKER) { "拷贝漫画下载标识无效" }
        val bookId = url.pathSegments.getOrNull(1).orEmpty()
        require(bookId.isNotBlank() && !bookId.contains('/') && !bookId.contains('#')) { "拷贝漫画作品标识无效" }
        val book = value(source.getDetail(bookId))
        val toc = value(source.getChapters(bookId))
        require(toc.isNotEmpty()) { "拷贝漫画目录为空，未生成电子书" }

        val records = JSONArray()
        val imageRecords = JSONArray()
        val assets = linkedMapOf<String, Pair<String, String>>()
        var complete = false
        try {
            ZipOutputStream(target.outputStream().buffered()).use { zip ->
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

                entry("mimetype", "application/epub+zip".toByteArray(), true)
                text(
                    "META-INF/container.xml",
                    """<?xml version="1.0" encoding="utf-8"?><container version="1.0" xmlns="urn:oasis:names:tc:opendocument:xmlns:container"><rootfiles><rootfile full-path="OEBPS/content.opf" media-type="application/oebps-package+xml"/></rootfiles></container>"""
                )

                for ((index, chapter) in toc.withIndex()) {
                    currentCoroutineContext().ensureActive()
                    val content = value(source.getChapterContent(chapter.id))
                    require(content.blocks.any { it.text.isNotBlank() || !it.imageUrl.isNullOrBlank() }) {
                        "第 ${index + 1} 卷正文为空，未生成缺章电子书"
                    }
                    val body = StringBuilder()
                    var textCharacters = 0
                    var textParagraphs = 0
                    var chapterImages = 0
                    for (block in content.blocks) {
                        val imageUrl = block.imageUrl
                        if (!imageUrl.isNullOrBlank()) {
                            val asset = assets[imageUrl] ?: run {
                                val bytes = source.fetchBytes(imageUrl, block.headers)
                                val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                                BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
                                require(options.outWidth > 0 && options.outHeight > 0) { "插图损坏，未生成缺图电子书" }
                                val mime = options.outMimeType ?: sniffImageMime(bytes) ?: error("插图格式无法识别")
                                val extension = when (mime) {
                                    "image/jpeg" -> "jpg"
                                    "image/png" -> "png"
                                    "image/gif" -> "gif"
                                    "image/webp" -> "webp"
                                    else -> error("插图格式不受支持")
                                }
                                val path = "Images/${assets.size}.$extension"
                                entry("OEBPS/$path", bytes)
                                imageRecords.put(JSONObject().put("url", imageUrl).put("path", path).put("sha256", hash(bytes)))
                                (path to mime).also { assets[imageUrl] = it }
                            }
                            body.append("<p><img src=\"").append(xml(asset.first)).append("\" alt=\"插图\"/></p>")
                            chapterImages += 1
                        } else {
                            val paragraphs = block.text.split(Regex("\r?\n")).map { it.trim() }.filter { it.isNotEmpty() }
                            for (paragraph in paragraphs) {
                                val tag = if (block.isHeading) "h2" else "p"
                                body.append('<').append(tag).append('>').append(xml(paragraph)).append("</").append(tag).append('>')
                                textCharacters += paragraph.length
                                textParagraphs += 1
                            }
                        }
                    }
                    require(textParagraphs > 0 || chapterImages > 0) { "第 ${index + 1} 卷没有可读取正文或插图，未生成残缺电子书" }
                    text(
                        "OEBPS/chapter$index.xhtml",
                        """<?xml version="1.0" encoding="utf-8"?><html xmlns="http://www.w3.org/1999/xhtml"><head><title>${xml(chapter.title)}</title></head><body><h1>${xml(chapter.title)}</h1>$body</body></html>"""
                    )
                    records.put(
                        JSONObject().put("url", chapter.id).put("title", chapter.title)
                            .put("textSha256", hash(content.text.toByteArray(Charsets.UTF_8)))
                            .put("characters", textCharacters).put("paragraphs", textParagraphs)
                            .put("images", chapterImages)
                    )
                    progress(index + 1, toc.size)
                    delay(150)
                }

                val latest = value(source.getChapters(bookId))
                require(toc.map { it.id to it.title } == latest.map { it.id to it.title }) {
                    "下载期间源站目录变化，请重试；未导入旧目录的残缺书籍"
                }
                val nav = toc.mapIndexed { i, chapter ->
                    "<li><a href=\"chapter$i.xhtml\">${xml(chapter.title)}</a></li>"
                }.joinToString("")
                text(
                    "OEBPS/nav.xhtml",
                    """<?xml version="1.0" encoding="utf-8"?><html xmlns="http://www.w3.org/1999/xhtml" xmlns:epub="http://www.idpf.org/2007/ops"><head><title>目录</title></head><body><nav epub:type="toc"><ol>$nav</ol></nav></body></html>"""
                )
                val manifest = toc.indices.joinToString("") {
                    "<item id=\"c$it\" href=\"chapter$it.xhtml\" media-type=\"application/xhtml+xml\"/>"
                } + assets.values.mapIndexed { i, pair ->
                    "<item id=\"img$i\" href=\"${xml(pair.first)}\" media-type=\"${xml(pair.second)}\"/>"
                }.joinToString("")
                val spine = toc.indices.joinToString("") { "<itemref idref=\"c$it\"/>" }
                text(
                    "OEBPS/content.opf",
                    """<?xml version="1.0" encoding="utf-8"?><package xmlns="http://www.idpf.org/2007/opf" version="3.0" unique-identifier="bookid"><metadata xmlns:dc="http://purl.org/dc/elements/1.1/"><dc:identifier id="bookid">${xml(source.id + ":" + bookId)}</dc:identifier><dc:title>${xml(book.title)}</dc:title><dc:creator>${xml(book.author)}</dc:creator><dc:language>zh</dc:language><meta property="dcterms:modified">${java.text.SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", java.util.Locale.US).apply { timeZone = java.util.TimeZone.getTimeZone("UTC") }.format(java.util.Date())}</meta></metadata><manifest><item id="nav" href="nav.xhtml" media-type="application/xhtml+xml" properties="nav"/>$manifest</manifest><spine>$spine</spine></package>"""
                )
                text(
                    "META-INF/ciallo-source.json",
                    JSONObject().put("sourceId", source.id).put("bookId", bookId)
                        .put("chapters", records).put("images", imageRecords).put("complete", true).toString()
                )
            }
            complete = true
        } catch (e: CancellationException) {
            throw e
        } finally {
            if (!complete) target.delete()
        }
    }

    private fun sniffImageMime(bytes: ByteArray): String? = when {
        bytes.size >= 8 &&
            bytes[0] == 0x89.toByte() && bytes[1] == 0x50.toByte() &&
            bytes[2] == 0x4E.toByte() && bytes[3] == 0x47.toByte() &&
            bytes[4] == 0x0D.toByte() && bytes[5] == 0x0A.toByte() &&
            bytes[6] == 0x1A.toByte() && bytes[7] == 0x0A.toByte() -> "image/png"
        bytes.size >= 3 &&
            bytes[0] == 0xFF.toByte() && bytes[1] == 0xD8.toByte() && bytes[2] == 0xFF.toByte() -> "image/jpeg"
        bytes.size >= 6 && (
            bytes.copyOfRange(0, 6).contentEquals("GIF87a".toByteArray(Charsets.US_ASCII)) ||
                bytes.copyOfRange(0, 6).contentEquals("GIF89a".toByteArray(Charsets.US_ASCII))
            ) -> "image/gif"
        bytes.size >= 12 &&
            bytes.copyOfRange(0, 4).contentEquals("RIFF".toByteArray(Charsets.US_ASCII)) &&
            bytes.copyOfRange(8, 12).contentEquals("WEBP".toByteArray(Charsets.US_ASCII)) -> "image/webp"
        else -> null
    }
}
