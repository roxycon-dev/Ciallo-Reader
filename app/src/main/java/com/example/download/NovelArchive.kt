package com.example.download

import com.example.data.readImportBytes
import com.example.source.impl.NovelPart
import org.json.JSONObject
import org.jsoup.Jsoup
import org.jsoup.parser.Parser
import java.io.File
import java.util.zip.ZipFile

/** Reuse only chapters identified by this app's own EPUB manifest, never title guesses. */
internal class NovelArchive private constructor(private val zip: ZipFile, manifest: JSONObject) : java.io.Closeable {
    private val rows = manifest.getJSONArray("chapters")
    private val index = (0 until rows.length()).associateBy { rows.getJSONObject(it).getString("url") }
    private val images = manifest.getJSONArray("images").let { list ->
        (0 until list.length()).map { list.getJSONObject(it) }
    }
    private val byPath = images.associateBy { it.getString("path") }
    private val byUrl = images.associateBy { it.getString("url") }
    val ids: Set<String> get() = index.keys
    val missing = manifest.optInt("missingCount")
    init { require(ids.size == rows.length()) }

    fun chapter(id: String): List<NovelPart>? {
        val i = index[id] ?: return null
        val doc = Jsoup.parse(bytes(zip, "OEBPS/chapter$i.xhtml").decodeToString(), "", Parser.xmlParser())
        val parts = doc.select("body > p, body > h2").map { node ->
            val image = node.selectFirst("img")
            if (image != null) NovelPart.Image(byPath.getValue(image.attr("src")).getString("url"))
            else NovelPart.Text(node.wholeText(), node.tagName() == "h2")
        }
        val text = parts.filterIsInstance<NovelPart.Text>().joinToString("\n\n") { it.value }
        val record = rows.getJSONObject(i)
        require(parts.isNotEmpty() && parts.count { it is NovelPart.Image } == record.getInt("images") &&
            downloadSha256(text.toByteArray()) == record.getString("textSha256")) { "原有章节校验失败，已保留书架原书" }
        return parts
    }
    fun image(url: String): ByteArray? {
        val record = byUrl[url] ?: return null
        return bytes(zip, "OEBPS/" + record.getString("path")).also {
            require(downloadSha256(it) == record.getString("sha256"))
        }
    }
    override fun close() = zip.close()

    companion object {
        private fun bytes(zip: ZipFile, path: String) =
            zip.getInputStream(requireNotNull(zip.getEntry(path))).use { it.readImportBytes(32 * 1024 * 1024) }

        fun open(file: File, source: String, book: String): NovelArchive {
            val zip = ZipFile(file)
            try {
                require(zip.getEntry("META-INF/ciallo-source.json") != null) {
                    "书架中是源站提供的整本文件，无法按章节合并，已保留原书"
                }
                val json = JSONObject(bytes(zip, "META-INF/ciallo-source.json").decodeToString())
                require(json.getString("sourceId") == source && json.getString("bookId") == book)
                return NovelArchive(zip, json)
            } catch (e: Exception) {
                zip.close()
                throw e
            }
        }
    }
}
