package com.example.data

import com.example.i18n.tr

import android.content.Context
import android.graphics.BitmapFactory
import android.net.Uri
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.xmlpull.v1.XmlPullParser
import org.xmlpull.v1.XmlPullParserFactory
import java.io.File
import java.io.FileOutputStream
import java.io.StringReader
import java.net.URLDecoder
import java.nio.charset.Charset
import java.nio.charset.StandardCharsets
import kotlinx.coroutines.ensureActive
import kotlin.coroutines.coroutineContext

object EpubParser {

    private const val TAG = "EpubParser"

    private fun imageBounds(file: File): BitmapFactory.Options =
        BitmapFactory.Options().apply {
            inJustDecodeBounds = true
            BitmapFactory.decodeFile(file.absolutePath, this)
        }

    fun isEpubFile(fileName: String): Boolean {
        return fileName.lowercase().endsWith(".epub")
    }

    suspend fun importEpub(
        context: Context,
        uri: Uri,
        fileName: String,
        bookDao: BookWriter,
        targetBookId: Int? = null
    ): Result<Book> = withContext(Dispatchers.IO) {
        val tempDir = File(context.cacheDir, "epub_${java.util.UUID.randomUUID()}").canonicalFile
        try {
            Log.d(TAG, "[EpubParser] Starting EPUB import for $fileName, uri: $uri")
            check(tempDir.mkdirs()) { "无法创建 EPUB 临时目录" }
            val files = unzipEpub(context, uri, tempDir)
            val opfFile = files.packageDocument()
            for (encryption in files.matching("META-INF/encryption.xml")) {
                val document = org.jsoup.Jsoup.parse(encryption.readText(), "", org.jsoup.parser.Parser.xmlParser())
                require(document.getAllElements().filter { it.tagName().substringAfter(':') == "EncryptionMethod" }.all { node ->
                    node.attr("Algorithm") in setOf("http://www.idpf.org/2008/embedding", "http://ns.adobe.com/pdf/enc#RC")
                }) { "EPUB 正文受 DRM 加密，无法导入" }
            }
            val opfDir = opfFile?.parentFile ?: tempDir

            // 3. Parse OPF file (metadata, manifest, spine)
            val parsedOpf = opfFile?.let { parseOpfXml(it, files) }
            val opfData = if (parsedOpf == null || parsedOpf.spineItemRefs.none { it in parsedOpf.manifestItems }) {
                files.recoverSpine(opfDir, parsedOpf)
            } else parsedOpf.copy(tocTitles = readTocTitles(opfFile, tempDir))
            val title = opfData.title.ifBlank { fileName.substringBeforeLast('.') }
            val author = opfData.author.ifBlank { "未知作者" }

            // 4. Create Book entry in database first
            val initialBook = Book(
                title = title,
                author = author,
                filePath = uri.toString(),
                contentType = "NOVEL",
                totalChapters = 0
            )

            // targetBookId 非空 = 老书补图片的迁移重解析：不新建书、失败也不删书
            //（老书在 Room 事务回滚保护下由调用方收尾）
            val bookId = targetBookId ?: bookDao.insertBook(initialBook).toInt()
            Log.d(TAG, "[EpubParser] Using book record ID: $bookId")

            val chapters = mutableListOf<Chapter>()
            var chapterOrder = 0
            val cssCache = mutableMapOf<File, String>()
            val packageMode = org.jsoup.Jsoup.parse(opfFile?.let(::readTextWithCharsetDetection).orEmpty(), "", org.jsoup.parser.Parser.xmlParser())
                .select("meta").mapNotNull { meta ->
                    if (meta.attr("name").equals("primary-writing-mode", true) ||
                        meta.attr("property").substringAfter(':').equals("writing-mode", true)) {
                        normalizeWritingMode(meta.attr("content").ifBlank { meta.text() })
                    } else null
                }.lastOrNull()

            // 5. Load XHTML files in spine order
            for (idref in opfData.spineItemRefs) {
                coroutineContext.ensureActive()
                val href = opfData.manifestItems[idref] ?: continue
                val path = decodeUrl(href.substringBefore('#').substringBefore('?')).replace('\\', '/')
                val xhtmlFile = files.chapter(opfDir, path) ?: error("EPUB 缺少正文文件：$href")

                val rawContent = if (xhtmlFile.extension.lowercase() in rasterExtensions) {
                    val escaped = android.net.Uri.encode(xhtmlFile.name)
                    """<html><body><img src="$escaped"/></body></html>"""
                } else readTextWithCharsetDetection(xhtmlFile)
                if (rawContent.isBlank()) continue

                // 5.1 XHTML 内嵌图片：EPUB 内图片用 epzip 零副本引用（不落盘），
                //     data URI 图仍落盘 imageDir；token 内嵌正文
                val imageDir = File(context.filesDir, "epub_images/$bookId")
                val withImages = embedImageTokens(rawContent, xhtmlFile, tempDir, imageDir, uri.toString())

                val key = xhtmlFile.relativeTo(opfDir.canonicalFile).invariantSeparatorsPath
                val sheets = epubStyleSheets(rawContent, xhtmlFile, tempDir, cssCache)
                for ((title, html) in sections(withImages, key, opfData.tocTitles)) {
                    val richText = readBookHtml(html, sheets, packageMode, chapterTitle = title)
                    for (part in richText.chapters(bookId, chapterOrder, title)) {
                        chapters.add(part)
                        chapterOrder++
                        if (chapters.size >= 32) { bookDao.insertChapters(chapters); chapters.clear() }
                    }
                }
            }

            if (chapterOrder == 0) {
                tempDir.deleteRecursively()
                if (targetBookId == null) File(context.filesDir, "epub_images/$bookId").deleteRecursively()
                if (targetBookId == null) bookDao.deleteBook(initialBook.copy(id = bookId))
                return@withContext Result.failure(Exception(tr("EPUB 文件中未找到有效的正文内容")))
            }

            // 6. Handle Cover Image if available
            Log.d(TAG, "[COVER] === START, file=$fileName ===")
            Log.d(TAG, "[COVER] 开始解析: $fileName")
            Log.d(TAG, "[COVER] container.xml 定位到 OPF 路径: ${opfFile?.absolutePath}")
            Log.d(TAG, "[COVER] 检测到 EPUB 版本: ${opfData.epubVersion}")
            Log.d(TAG, "[COVER] EPUB3 properties=cover-image 匹配结果: ${if (!opfData.epub3CoverHref.isNullOrBlank()) "找到" else tr("未找到")}, item id=${opfData.epub3CoverId ?: ""}, href=${opfData.epub3CoverHref ?: ""}")
            Log.d(TAG, "[COVER] EPUB2 meta name=cover 匹配结果: ${if (!opfData.epub2CoverId.isNullOrBlank()) "找到" else tr("未找到")}, content(id)=${opfData.epub2CoverId ?: ""}")
            Log.d(TAG, "[COVER] manifest 中按 id 查找 href 结果: ${opfData.epub2CoverHref ?: ""}")
            val fullParsedPath = if (!opfData.coverHref.isNullOrBlank()) File(opfDir, decodeUrl(opfData.coverHref)).absolutePath else ""
            Log.d(TAG, "[COVER] href 相对 OPF 目录解析后的完整路径: $fullParsedPath")

            var finalCoverFile: File? = null
            var coverSource = "none"

            // Layer 1: Spec-based extraction
            val (specCoverFile, matchedEntryName) = findMatchingCoverFile(opfDir, tempDir, opfData.coverHref)
            Log.d(TAG, "[COVER] zip 内查找该路径结果: ${if (specCoverFile != null) tr("找到") else tr("未找到")}, 实际匹配的 entry 名: ${matchedEntryName ?: ""}")

            if (specCoverFile != null && specCoverFile.exists() && specCoverFile.isFile) {
                // Verify decoding
                val bounds = imageBounds(specCoverFile)
                if (bounds.outWidth > 0 && bounds.outHeight > 0) {
                    Log.d(TAG, "[COVER] 规格封面尺寸: ${bounds.outWidth}x${bounds.outHeight}")
                    finalCoverFile = specCoverFile
                    coverSource = "spec"
                } else {
                    Log.e(TAG, "[COVER] 规格封面解码失败，将进入暴力兜底")
                }
            }

            // Layer 2: Violent Fallback
            if (finalCoverFile == null) {
                Log.d(TAG, "[COVER] 规格解析未获取到有效封面，执行暴力兜底流程...")
                val imageExtensions = rasterExtensions
                val allImages = tempDir.walkTopDown().filter { file ->
                    file.isFile && file.extension.lowercase() in imageExtensions
                }.toList()

                Log.d(TAG, "[COVER] 暴力扫描全部图片文件，共找到 ${allImages.size} 个图片")
                for (img in allImages) {
                    Log.d(TAG, "[COVER] 扫描到图片: ${img.absolutePath}, 大小: ${img.length()} 字节")
                }

                if (allImages.isNotEmpty()) {
                    var selectedImgFile: File? = null

                    // Priority 1: Filename contains "cover" (case-insensitive)
                    val coverMatch = allImages.firstOrNull { file ->
                        file.nameWithoutExtension.lowercase().contains("cover")
                    }
                    if (coverMatch != null) {
                        Log.d(TAG, "[COVER] 命中 优先级1 (包含'cover'的文件名): ${coverMatch.absolutePath}")
                        val bounds = imageBounds(coverMatch)
                        if (bounds.outWidth > 0 && bounds.outHeight > 0) {
                            selectedImgFile = coverMatch
                        } else {
                            Log.e(TAG, "[COVER] 优先级1 图片解码失败")
                        }
                    }

                    // Priority 2: First image tag inside the first spine XHTML file
                    if (selectedImgFile == null && opfData.spineItemRefs.isNotEmpty()) {
                        val firstSpineId = opfData.spineItemRefs.first()
                        val firstSpineHref = opfData.manifestItems[firstSpineId]
                        if (!firstSpineHref.isNullOrBlank()) {
                            val xhtmlFile = File(opfDir, decodeUrl(firstSpineHref))
                            if (xhtmlFile.exists() && xhtmlFile.isFile) {
                                val xhtmlText = xhtmlFile.readText()
                                val imgPattern = java.util.regex.Pattern.compile("<(?:img|image)[^>]+(?:src|href)=[\"']([^\"']+)[\"']", java.util.regex.Pattern.CASE_INSENSITIVE)
                                val matcher = imgPattern.matcher(xhtmlText)
                                while (matcher.find()) {
                                    val relSrc = matcher.group(1)
                                    if (!relSrc.isNullOrBlank()) {
                                        val cleanSrc = decodeUrl(relSrc.substringBefore('#').substringBefore('?'))
                                        val spineDir = xhtmlFile.parentFile ?: tempDir
                                        val candidateFile = File(spineDir, cleanSrc)
                                        val foundMatch = allImages.firstOrNull {
                                            it.absolutePath == candidateFile.absolutePath || it.name.lowercase() == File(cleanSrc).name.lowercase()
                                        }
                                        if (foundMatch != null && foundMatch.exists()) {
                                            Log.d(TAG, "[COVER] 命中 优先级2 (首章节首图): ${foundMatch.absolutePath}")
                                            val bounds = imageBounds(foundMatch)
                                            if (bounds.outWidth > 0 && bounds.outHeight > 0) {
                                                selectedImgFile = foundMatch
                                                break
                                            } else {
                                                Log.e(TAG, "[COVER] 优先级2 图片解码失败")
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }

                    // Priority 3: Largest image file by size
                    if (selectedImgFile == null) {
                        val largestImg = allImages.maxByOrNull { it.length() }
                        if (largestImg != null) {
                            Log.d(TAG, "[COVER] 命中 优先级3 (最大体积图): ${largestImg.absolutePath}, 大小: ${largestImg.length()} 字节")
                            val bounds = imageBounds(largestImg)
                            if (bounds.outWidth > 0 && bounds.outHeight > 0) {
                                selectedImgFile = largestImg
                            } else {
                                Log.e(TAG, "[COVER] 优先级3 图片解码失败")
                            }
                        }
                    }

                    if (selectedImgFile != null) {
                        finalCoverFile = selectedImgFile
                        coverSource = "fallback"
                    }
                }
            }

            Log.d(TAG, "[COVER] 封面来源: $coverSource")

            var coverUri: String? = null
            if (finalCoverFile != null) {
                Log.d(TAG, "[COVER] 最终封面图片字节大小: ${finalCoverFile.length()}")

                val coverDir = File(context.filesDir, "epub_covers")
                if (!coverDir.exists()) coverDir.mkdirs()
                val ext = finalCoverFile.extension.ifBlank { "jpg" }
                val destCover = File(coverDir, "cover_${bookId}_${System.currentTimeMillis()}.$ext")
                finalCoverFile.copyTo(destCover, overwrite = true)
                coverUri = destCover.absolutePath
                Log.d(TAG, "[COVER] 缓存文件写入路径: ${destCover.absolutePath}, 写入是否成功: ${destCover.exists()}, 文件大小: ${destCover.length()}")
            } else {
                Log.w(TAG, "[COVER] 未能在 zip 内找到任何封面图片文件")
            }

            Log.d(TAG, "[COVER] Book.coverPath 最终赋值: $coverUri")

            // 7. Save chapters and update book metadata
            bookDao.insertChapters(chapters)
            val finalBook = initialBook.copy(
                id = bookId,
                coverUri = coverUri,
                totalChapters = chapterOrder
            )
            bookDao.updateBook(finalBook)
            Log.d(TAG, "[COVER] 写入数据库结果: 成功")

            Log.d(TAG, "[EpubParser] Successfully imported EPUB book '${finalBook.title}' with $chapterOrder chapters.")
            Result.success(finalBook)
        } catch (t: Throwable) {
            if (t is kotlinx.coroutines.CancellationException) throw t
            Log.e(TAG, "[EpubParser] Error during EPUB import", t)
            Result.failure(Exception(t.localizedMessage ?: "EPUB 解析失败", t))
        } finally {
            // Cancellation during parsing must not retain the expanded archive.
            tempDir.deleteRecursively()
        }
    }

    // Keep actual paths for epzip image references. Only recover mismatched
    // casing if the archive has exactly one matching file.
    private class EpubFiles(private val root: File, private val files: List<File>) {
        private val byPath = files.groupBy { it.path.lowercase() }

        fun matching(suffix: String) = files.filter {
            it.relativeTo(root).invariantSeparatorsPath.let { path ->
                path.equals(suffix, true) || path.endsWith("/$suffix", true)
            }
        }

        fun resolve(base: File, path: String): File? {
            val prefix = base.relativeTo(root).invariantSeparatorsPath
            val target = ArchiveBudget.destination(root, if (prefix.isEmpty()) path else "$prefix/$path")
            return target.takeIf { it.isFile } ?: byPath[target.path.lowercase()]?.singleOrNull()
        }

        private val byName by lazy { files.groupBy { it.name.lowercase() } }

        fun chapter(base: File, path: String): File? {
            // Resolve and validate containment before trying a moved chapter.
            val exact = if (path.startsWith('/')) resolve(root, path.drop(1)) else resolve(base, path)
            return exact ?: byName[path.substringAfterLast('/').lowercase()]?.singleOrNull()
        }

        fun recoverSpine(base: File, original: OpfData?): OpfData {
            val documents = files.filter {
                it.extension.lowercase() in setOf("xhtml", "html", "htm") &&
                    it.nameWithoutExtension.lowercase() !in setOf("nav", "toc", "cover") &&
                    it.relativeTo(root).invariantSeparatorsPath.split('/').none { part -> part == "__MACOSX" || part.startsWith('.') }
            }.sortedWith { a, b -> ComicParser.naturalOrderCompare(a.path, b.path) }
            require(documents.isNotEmpty()) { "EPUB 缺少有效目录和正文文件" }
            val manifest = documents.mapIndexed { index, file ->
                index.toString() to Uri.encode(file.relativeTo(base).invariantSeparatorsPath, "/")
            }.toMap()
            val data = original ?: OpfData("", "", null, "2", manifestItems = manifest, spineItemRefs = emptyList())
            return data.copy(manifestItems = manifest, spineItemRefs = manifest.keys.toList())
        }

        fun packageDocument(): File? {
            val container = resolve(root, "META-INF/container.xml") ?: matching("META-INF/container.xml").singleOrNull()
            if (container != null) {
                val path = parseContainerXml(container)
                if (!path.isNullOrBlank()) {
                    resolve(container.parentFile!!.parentFile!!, decodeUrl(path))?.let { return it }
                }
            }
            val packages = files.filter { it.extension.equals("opf", true) }
            require(packages.size <= 1) { "EPUB 中存在多个 OPF 文件，请检查 META-INF/container.xml" }
            return packages.singleOrNull()
        }
    }

    private suspend fun unzipEpub(context: Context, uri: Uri, destDir: File): EpubFiles {
        val job = coroutineContext
        val local = uri.path?.takeIf { uri.scheme == "file" }?.let(::File)
        val archive = local ?: File.createTempFile("book-", ".epub", context.cacheDir)
        try {
            if (local == null) {
                val source = context.contentResolver.openInputStream(uri) ?: error("无法读取 EPUB 文件")
                source.use { input -> archive.outputStream().use { output ->
                    copyLocalImportBytes(input, output, destDir::getUsableSpace) { job.ensureActive() }
                } }
            }
            val files = mutableListOf<File>()
            openBookZip(archive).use { zip ->
                require(zip.size() <= 10_000) { tr("压缩包条目过多") }
                val budget = ArchiveBudget()
                for (entry in zip.entries()) {
                    job.ensureActive()
                    val target = ArchiveBudget.destination(destDir, entry.name)
                    zip.getInputStream(entry).use { input ->
                        if (entry.isDirectory) {
                            budget.copyEntry(input, entry = entry) { job.ensureActive() }
                        } else {
                            require(entry.size <= destDir.usableSpace - IMPORT_RESERVE) { tr("存储空间不足") }
                            target.parentFile?.mkdirs()
                            target.outputStream().use { out ->
                                budget.copyEntry(input, out, entry) { job.ensureActive() }
                            }
                            files.add(target)
                        }
                    }
                }
            }
            return EpubFiles(destDir, files)
        } finally {
            if (local == null) archive.delete()
        }
    }

    private fun parseContainerXml(containerFile: File): String? =
        org.jsoup.Jsoup.parse(readTextWithCharsetDetection(containerFile), "", org.jsoup.parser.Parser.xmlParser())
            .getAllElements().firstOrNull {
                it.tagName().substringAfter(':').equals("rootfile", true) && it.hasAttr("full-path")
            }?.attr("full-path")?.trim()

    private data class OpfData(
        val title: String,
        val author: String,
        val coverHref: String?,
        val epubVersion: String,
        val epub3CoverHref: String? = null,
        val epub3CoverId: String? = null,
        val epub2CoverId: String? = null,
        val epub2CoverHref: String? = null,
        val manifestItems: Map<String, String>, // id -> href
        val spineItemRefs: List<String>,       // list of idref
        val tocTitles: Map<String, String> = emptyMap() // href -> title
    )

    private fun findMatchingCoverFile(opfDir: File, tempDir: File, rawCoverHref: String?): Pair<File?, String?> {
        if (rawCoverHref.isNullOrBlank()) return Pair(null, null)
        val cleanHref = decodeUrl(rawCoverHref.trimStart('/').substringBefore('?').substringBefore('#'))

        // 1. Direct match in opfDir
        val fileOpf = File(opfDir, cleanHref).canonicalFile
        if (!fileOpf.path.startsWith(tempDir.path + File.separator)) return Pair(null, null)
        if (fileOpf.exists() && fileOpf.isFile) {
            return Pair(fileOpf, fileOpf.relativeToOrNull(tempDir)?.path ?: fileOpf.name)
        }

        // 2. Direct match in tempDir
        val fileTemp = File(tempDir, cleanHref).canonicalFile
        if (!fileTemp.path.startsWith(tempDir.path + File.separator)) return Pair(null, null)
        if (fileTemp.exists() && fileTemp.isFile) {
            return Pair(fileTemp, fileTemp.relativeToOrNull(tempDir)?.path ?: fileTemp.name)
        }

        val cleanLower = cleanHref.lowercase()
        val cleanNameLower = File(cleanHref).name.lowercase()

        // 3. Case-insensitive search in opfDir
        val matchOpf = opfDir.walkTopDown().firstOrNull { file ->
            if (!file.isFile) return@firstOrNull false
            val relPath = file.relativeToOrNull(opfDir)?.path?.replace('\\', '/')?.lowercase() ?: ""
            relPath == cleanLower || file.name.lowercase() == cleanNameLower
        }
        if (matchOpf != null) {
            return Pair(matchOpf, matchOpf.relativeToOrNull(tempDir)?.path ?: matchOpf.name)
        }

        // 4. Case-insensitive search in tempDir
        val matchTemp = tempDir.walkTopDown().firstOrNull { file ->
            if (!file.isFile) return@firstOrNull false
            val relPath = file.relativeToOrNull(tempDir)?.path?.replace('\\', '/')?.lowercase() ?: ""
            relPath == cleanLower || file.name.lowercase() == cleanNameLower
        }
        if (matchTemp != null) {
            return Pair(matchTemp, matchTemp.relativeToOrNull(tempDir)?.path ?: matchTemp.name)
        }

        return Pair(null, null)
    }

    private fun parseOpfXml(opfFile: File, files: EpubFiles): OpfData {
        var title = ""
        var author = ""
        var coverId: String? = null
        var epub3CoverHref: String? = null
        var epub3CoverId: String? = null
        var epub2CoverHref: String? = null
        var guideCoverHref: String? = null
        var epubVersion = "2"
        val manifest = mutableMapOf<String, String>()
        val spine = mutableListOf<String>()

        try {
            val xmlText = readTextWithCharsetDetection(opfFile)
            val factory = XmlPullParserFactory.newInstance()
            factory.isNamespaceAware = false
            val parser = factory.newPullParser()
            parser.setInput(StringReader(xmlText))

            var eventType = parser.eventType
            var currentTag = ""

            while (eventType != XmlPullParser.END_DOCUMENT) {
                when (eventType) {
                    XmlPullParser.START_TAG -> {
                        currentTag = parser.name
                        val tagLower = currentTag.substringAfter(':').lowercase()
                        if (tagLower == "package") {
                            for (i in 0 until parser.attributeCount) {
                                if (parser.getAttributeName(i).lowercase() == "version") {
                                    val verVal = parser.getAttributeValue(i)
                                    if (verVal.startsWith("3")) {
                                        epubVersion = "3"
                                    }
                                }
                            }
                        }
                        when (tagLower) {
                            "item" -> {
                                var id: String? = null
                                var href: String? = null
                                var properties: String? = null
                                for (i in 0 until parser.attributeCount) {
                                    val attrName = parser.getAttributeName(i).lowercase()
                                    val attrVal = parser.getAttributeValue(i)
                                    if (attrName == "id" || attrName.endsWith(":id")) id = attrVal
                                    if (attrName == "href" || attrName.endsWith(":href")) href = attrVal
                                    if (attrName == "properties" || attrName.endsWith(":properties")) properties = attrVal
                                }
                                if (!id.isNullOrBlank() && !href.isNullOrBlank()) {
                                    manifest[id] = href
                                    if (properties?.contains("cover-image") == true) {
                                        epub3CoverHref = href
                                        epub3CoverId = id
                                    }
                                }
                            }
                            "itemref" -> {
                                var idref: String? = null
                                for (i in 0 until parser.attributeCount) {
                                    val attrName = parser.getAttributeName(i).lowercase()
                                    if (attrName == "idref" || attrName.endsWith(":idref")) idref = parser.getAttributeValue(i)
                                }
                                if (!idref.isNullOrBlank()) {
                                    spine.add(idref)
                                }
                            }
                            "meta" -> {
                                var name: String? = null
                                var content: String? = null
                                var property: String? = null
                                for (i in 0 until parser.attributeCount) {
                                    val attrName = parser.getAttributeName(i).lowercase()
                                    val attrVal = parser.getAttributeValue(i)
                                    if (attrName == "name" || attrName.endsWith(":name")) name = attrVal
                                    if (attrName == "content" || attrName.endsWith(":content")) content = attrVal
                                    if (attrName == "property" || attrName.endsWith(":property")) property = attrVal
                                }
                                if (name.equals("cover", ignoreCase = true) && !content.isNullOrBlank()) {
                                    coverId = content
                                } else if (property.equals("cover-image", ignoreCase = true) && !content.isNullOrBlank()) {
                                    epub3CoverHref = content
                                }
                            }
                            "reference" -> {
                                var type: String? = null
                                var href: String? = null
                                for (i in 0 until parser.attributeCount) {
                                    val attrName = parser.getAttributeName(i).lowercase()
                                    val attrVal = parser.getAttributeValue(i)
                                    if (attrName == "type" || attrName.endsWith(":type")) type = attrVal
                                    if (attrName == "href" || attrName.endsWith(":href")) href = attrVal
                                }
                                if (type.equals("cover", ignoreCase = true) && !href.isNullOrBlank()) {
                                    guideCoverHref = href
                                }
                            }
                        }
                    }
                    XmlPullParser.TEXT -> {
                        val text = parser.text?.trim() ?: ""
                        if (text.isNotBlank()) {
                            when (currentTag.lowercase()) {
                                "dc:title", "title" -> if (title.isBlank()) title = text
                                "dc:creator", "creator" -> if (author.isBlank()) author = text
                            }
                        }
                    }
                }
                eventType = parser.next()
            }

            if (coverId != null && epub2CoverHref == null) {
                epub2CoverHref = manifest[coverId]
            }
        } catch (e: Exception) {
            Log.e(TAG, "[EpubParser] Error parsing OPF XML", e)
        }

        // Priority resolution
        var finalCoverHref: String? = null
        if (!epub3CoverHref.isNullOrBlank()) {
            finalCoverHref = epub3CoverHref
            Log.d(TAG, "[EpubParser] Found EPUB3 cover-image in manifest/meta: $finalCoverHref")
        } else if (!epub2CoverHref.isNullOrBlank()) {
            finalCoverHref = epub2CoverHref
            Log.d(TAG, "[EpubParser] Found EPUB2 meta cover id '$coverId' -> href: $finalCoverHref")
        } else if (!guideCoverHref.isNullOrBlank()) {
            Log.d(TAG, "[EpubParser] [Fallback Branch] Trying guide reference cover fallback: $guideCoverHref")
            if (guideCoverHref.endsWith(".xhtml", ignoreCase = true) || guideCoverHref.endsWith(".html", ignoreCase = true)) {
                val guideFile = files.resolve(opfFile.parentFile!!, decodeUrl(guideCoverHref))
                if (guideFile != null) {
                    val htmlText = guideFile.readText()
                    val imgMatcher = java.util.regex.Pattern.compile("<(?:img|image)[^>]+(?:src|href)=[\"']([^\"']+)[\"']", java.util.regex.Pattern.CASE_INSENSITIVE).matcher(htmlText)
                    if (imgMatcher.find()) {
                        val extractedImg = imgMatcher.group(1)
                        if (!extractedImg.isNullOrBlank()) {
                            val guideDirRel = guideCoverHref.substringBeforeLast('/', "")
                            finalCoverHref = if (guideDirRel.isNotEmpty()) "$guideDirRel/$extractedImg" else extractedImg
                            Log.d(TAG, "[EpubParser] [Fallback Branch] Extracted image from guide HTML: $finalCoverHref")
                        }
                    }
                }
            } else {
                finalCoverHref = guideCoverHref
            }
        } else {
            Log.d(TAG, "[EpubParser] No cover image declaration found (EPUB3 / EPUB2 / Guide all empty).")
        }

        return OpfData(
            title = title,
            author = author,
            coverHref = finalCoverHref,
            epubVersion = epubVersion,
            epub3CoverHref = epub3CoverHref,
            epub3CoverId = epub3CoverId,
            epub2CoverId = coverId,
            epub2CoverHref = epub2CoverHref,
            manifestItems = manifest,
            spineItemRefs = spine.ifEmpty {
                manifest.filterValues { href ->
                    href.substringBefore('#').substringBefore('?').substringAfterLast('.').lowercase() in
                        setOf("html", "xhtml", "htm")
                }.keys.toList()
            }
        )
    }

    private fun readTextWithCharsetDetection(file: File): String {
        return try {
            val bytes = file.readBytes()
            if (bytes.isEmpty()) return ""

            // Handle UTF-8 BOM
            if (bytes.size >= 3 && bytes[0] == 0xEF.toByte() && bytes[1] == 0xBB.toByte() && bytes[2] == 0xBF.toByte()) {
                return String(bytes, 3, bytes.size - 3, StandardCharsets.UTF_8)
            }

            // Check XML/HTML declaration encoding
            val sampleSize = minOf(bytes.size, 2048)
            val headerSample = String(bytes, 0, sampleSize, StandardCharsets.ISO_8859_1)
            val encodingMatch = Regex("""(?:xml.*encoding|charset)\s*=\s*["']?([a-zA-Z0-9_-]+)["']?""", RegexOption.IGNORE_CASE)
                .find(headerSample)

            val charsetName = encodingMatch?.groupValues?.getOrNull(1)
            if (!charsetName.isNullOrBlank()) {
                try {
                    val cs = Charset.forName(charsetName)
                    return String(bytes, cs)
                } catch (_: Exception) { }
            }

            String(bytes, CharsetSniffer.detect(bytes))
        } catch (e: Exception) {
            throw IllegalArgumentException("EPUB 文本编码无法识别：${file.name}",e)
        }
    }

    private fun readTocTitles(opf: File, root: File):Map<String,String> {
        // Android's /data/user/0 and /data/data can refer to the same directory.
        // Resolve both before computing relative paths, while keeping archive containment checks.
        val canonicalRoot = root.canonicalFile
        val result=linkedMapOf<String,String>()
        val opfDocument=org.jsoup.Jsoup.parse(readTextWithCharsetDetection(opf),"",org.jsoup.parser.Parser.xmlParser())
        val tocFiles=opfDocument.select("item").filter { it.attr("properties").split(' ').contains("nav") || it.attr("media-type")=="application/x-dtbncx+xml" }
        for(item in tocFiles) {
            // A root-level OPF has an empty relative directory. Adding '/' to it
            // turns a valid toc.ncx/nav.xhtml into an absolute path and rejects the book.
            val directory = opf.parentFile!!.canonicalFile.relativeTo(canonicalRoot).invariantSeparatorsPath
            val prefix = if (directory.isEmpty()) "" else "$directory/"
            val toc=ArchiveBudget.destination(canonicalRoot,prefix+decodeUrl(item.attr("href")))
            if(!toc.isFile) continue
            val doc=org.jsoup.Jsoup.parse(readTextWithCharsetDetection(toc),"",org.jsoup.parser.Parser.xmlParser())
            val links=if(toc.extension.lowercase()=="ncx") doc.select("navPoint") else doc.select("nav[epub:type=toc] a[href], nav a[href]")
            for(link in links) {
                val href=if(link.tagName()=="navPoint") link.selectFirst("content")?.attr("src") else link.attr("href")
                val title=if(link.tagName()=="navPoint") link.selectFirst("navLabel")?.text() else link.text()
                if(href.isNullOrBlank() || title.isNullOrBlank()) continue
                val target=File(toc.parentFile,decodeUrl(href.substringBefore('#'))).canonicalFile
                if(!target.canonicalPath.startsWith(canonicalRoot.canonicalPath.trimEnd(File.separatorChar) + File.separator)) continue
                val key=target.relativeTo(opf.parentFile!!.canonicalFile).invariantSeparatorsPath +
                    href.substringAfter('#', "").let { if (it.isEmpty()) "" else "#" + decodeUrl(it) }
                result.putIfAbsent(key,title.trim())
            }
        }
        return result
    }

    // A single spine document may contain the entire book (e.g. Shaft).
    internal fun sections(html: String, key: String, toc: Map<String, String>): List<Pair<String, String>> {
        val anchors = toc.filterKeys { it.startsWith("$key#") }.mapKeys { it.key.removePrefix("$key#") }
        val fallback = toc[key] ?: anchors.values.firstOrNull()
        if (anchors.isEmpty()) return listOf(extractChapterTitle(html, fallback) to html)
        val doc = org.jsoup.Jsoup.parse(html, "", org.jsoup.parser.Parser.htmlParser().setTrackPosition(true))
        val body = doc.body()
        val start = body.sourceRange().end().pos().coerceAtLeast(0)
        val cuts = body.select("[id], a[name]").mapNotNull { node ->
            val label = anchors[node.id()] ?: anchors[node.attr("name")] ?: return@mapNotNull null
            val offset = node.sourceRange().start().pos()
            if (offset < start) null else offset to label
        }.distinctBy { it.first }.sortedBy { it.first }
        if (cuts.isEmpty() || (cuts.size == 1 && toc[key] == null)) {
            return listOf(extractChapterTitle(html, cuts.firstOrNull()?.second ?: fallback) to html)
        }
        val prefix = html.substring(0, start)
        return buildList {
            val intro = html.substring(start, cuts.first().first)
            if (intro.contains("[IMG:") || org.jsoup.Jsoup.parseBodyFragment(intro).text().isNotBlank()) {
                add(extractChapterTitle(prefix + intro, toc[key]) to (prefix + intro))
            }
            cuts.forEachIndexed { i, (offset, label) ->
                add(label to prefix + html.substring(offset, cuts.getOrNull(i + 1)?.first ?: html.length))
            }
        }
    }

    private fun isValidUtf8(bytes: ByteArray): Boolean {
        var i = 0
        while (i < bytes.size) {
            val b = bytes[i].toInt() and 0xFF
            if (b <= 0x7F) {
                i++
            } else if (b in 0xC2..0xDF) {
                if (i + 1 >= bytes.size) return false
                val b2 = bytes[i + 1].toInt() and 0xFF
                if (b2 !in 0x80..0xBF) return false
                i += 2
            } else if (b in 0xE0..0xEF) {
                if (i + 2 >= bytes.size) return false
                val b2 = bytes[i + 1].toInt() and 0xFF
                val b3 = bytes[i + 2].toInt() and 0xFF
                if (b2 !in 0x80..0xBF || b3 !in 0x80..0xBF) return false
                i += 3
            } else if (b in 0xF0..0xF4) {
                if (i + 3 >= bytes.size) return false
                val b2 = bytes[i + 1].toInt() and 0xFF
                val b3 = bytes[i + 2].toInt() and 0xFF
                val b4 = bytes[i + 3].toInt() and 0xFF
                if (b2 !in 0x80..0xBF || b3 !in 0x80..0xBF || b4 !in 0x80..0xBF) return false
                i += 4
            } else {
                return false
            }
        }
        return true
    }

    private fun extractChapterTitle(rawHtml: String, tocTitle: String?): String {
        if (!tocTitle.isNullOrBlank()) return tocTitle

        // Try <h1>, <h2>, <h3>, <title> tags
        val titleRegex = Regex("""<(?:h1|h2|h3|title)[^>]*>(.*?)</(?:h1|h2|h3|title)>""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
        val titleTagMatch = titleRegex.find(rawHtml)

        if (titleTagMatch != null) {
            val clean = extractCleanTextFromHtml(titleTagMatch.groupValues[1]).trim()
            if (clean.isNotBlank() && clean.length < 50) {
                return clean
            }
        }

        // Try first non-empty line of extracted text
        val cleanText = extractCleanTextFromHtml(rawHtml)
        val firstLine = cleanText.lineSequence().firstOrNull { it.isNotBlank() }?.trim() ?: ""
        if (firstLine.isNotBlank()) {
            return if (firstLine.length > 30) firstLine.take(30) + "..." else firstLine
        }

        return "未命名章节"
    }

    private val rasterExtensions = setOf("jpg", "jpeg", "png", "webp", "gif", "bmp", "avif", "heic", "heif")
    private val imageMarkup = Regex("""<(?:svg|img|(?:svg:)?image|picture|object|embed)\b|url\s*\(""", RegexOption.IGNORE_CASE)
    private val backgroundUrl = Regex("""background(?:-image)?\s*:[^;]*?url\(\s*["']?([^"')]+)""", RegexOption.IGNORE_CASE)

    private fun embedImageTokens(
        rawContent: String,
        xhtmlFile: File,
        epubRootDir: File,
        imageDir: File,
        bookUri: String
    ): String {
        if (!imageMarkup.containsMatchIn(rawContent)) return rawContent
        val copied = HashMap<String, String>()
        val doc = org.jsoup.Jsoup.parse(rawContent, "", org.jsoup.parser.Parser.xmlParser())
        doc.outputSettings().prettyPrint(false)
        for (element in doc.select("svg, picture, img, image, svg|image, object[data], embed[src], [style*=url]")) {
            if (element.ownerDocument() != doc) continue
            if (element.normalName() == "svg") {
                if (element.selectFirst("image, svg|image") == null) {
                    val png = renderSvg(element.outerHtml()) ?: continue
                    val token = storeImage(png, imageDir) ?: continue
                    element.replaceWith(org.jsoup.nodes.TextNode(token))
                }
                continue
            }
            val candidates = sequence {
                val nodes = if (element.normalName() == "picture") element.select("img, source") else listOf(element)
                for (node in nodes) {
                    for (attr in listOf("data-src", "data-original", "src", "xlink:href", "href", "data")) {
                        if (node.hasAttr(attr)) yield(node.attr(attr))
                    }
                    if (node.hasAttr("srcset")) yieldAll(node.attr("srcset").split(',').map { it.trim().substringBefore(' ') })
                }
                backgroundUrl.find(element.attr("style"))?.let { yield(it.groupValues[1]) }
            }
            val token = candidates.firstNotNullOfOrNull { raw ->
                val src = raw.trim()
                copied[src] ?: buildImageToken(src, xhtmlFile, epubRootDir, imageDir, bookUri)?.also { copied[src] = it }
            } ?: continue
            val text = org.jsoup.nodes.TextNode(token)
            if (element.normalName() in setOf("picture", "img", "image", "svg:image", "object", "embed")) {
                element.replaceWith(text)
            } else element.prependChild(text)
        }
        return doc.outerHtml()
    }

    private fun buildImageToken(src: String, xhtml: File, rootDir: File, imageDir: File, bookUri: String): String? {
        if (src.isBlank()) return null
        val bytes = if (src.startsWith("data:", true)) {
            decodeInlineImage(src) ?: return null
        } else {
            val root = rootDir.canonicalFile
            val path = decodeUrl(src.substringBefore('#').substringBefore('?')).replace('\\', '/')
            if (path.contains(':') || path.startsWith("//")) return null
            val file = runCatching { File(if (path.startsWith('/')) root else xhtml.parentFile, path.trimStart('/')).canonicalFile }.getOrNull() ?: return null
            if (!file.path.startsWith(root.path + File.separator) || !file.isFile) return null
            val entry = file.relativeTo(root).invariantSeparatorsPath
            if (file.extension.equals("svg", true) && file.length() <= 2_000_000) {
                val svg = readTextWithCharsetDetection(file)
                val child = org.jsoup.Jsoup.parse(svg, "", org.jsoup.parser.Parser.xmlParser()).selectFirst("image, svg|image")
                if (child != null) {
                    val ref = child.attr("href").ifBlank { child.attr("xlink:href") }
                    if (xhtml.extension.equals("svg", true)) return null
                    return buildImageToken(ref, file, rootDir, imageDir, bookUri)
                }
                return storeImage(renderSvg(svg) ?: return null, imageDir)
            }
            if (bookUri.startsWith("file:") && '!' !in bookUri && entry.none { it in "|]" }) {
                val bounds = imageBounds(file)
                if (bounds.outWidth > 0 && bounds.outHeight > 0)
                    return "[IMG:epzip:$bookUri!$entry|${bounds.outWidth}|${bounds.outHeight}]"
            }
            if (file.length() > 32 * 1024 * 1024) return null
            file.readBytes()
        }
        val raster = when {
            src.startsWith("data:image/svg+xml", true) -> renderSvg(bytes.toString(Charsets.UTF_8)) ?: return null
            com.example.library.ImageBytes.isAvif(bytes) -> com.example.library.ImageBytes.normalizeImage(bytes)
            else -> bytes
        }
        return storeImage(raster, imageDir)
    }

    private fun renderSvg(xml: String): ByteArray? {
        if (xml.length > 2_000_000 || xml.contains("<!ENTITY", true) || xml.contains("<!DOCTYPE", true)) return null
        return runCatching {
            val svg = com.caverock.androidsvg.SVG.getFromString(xml)
            val box = svg.documentViewBox
            val w = svg.documentWidth.takeIf { it > 0 } ?: box?.width() ?: 1024f
            val h = svg.documentHeight.takeIf { it > 0 } ?: box?.height() ?: 1024f
            val scale = minOf(1f, 2048f / maxOf(w, h))
            val bitmap = android.graphics.Bitmap.createBitmap((w * scale).toInt().coerceIn(1, 2048),
                (h * scale).toInt().coerceIn(1, 2048), android.graphics.Bitmap.Config.ARGB_8888)
            try {
                if (box == null) svg.setDocumentViewBox(0f, 0f, w, h)
                svg.setDocumentWidth("100%")
                svg.setDocumentHeight("100%")
                svg.renderToCanvas(android.graphics.Canvas(bitmap))
                java.io.ByteArrayOutputStream().use {
                    bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it)
                    it.toByteArray()
                }
            } finally { bitmap.recycle() }
        }.getOrNull()
    }

    private fun storeImage(bytes: ByteArray, imageDir: File): String? {
        val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
        if (opts.outWidth <= 0 || opts.outHeight <= 0) return null
        imageDir.mkdirs()
        val target = File.createTempFile("img_", ".${opts.outMimeType?.substringAfter('/') ?: "img"}", imageDir)
        target.writeBytes(bytes)
        return "[IMG:${target.absolutePath}|${opts.outWidth}|${opts.outHeight}]"
    }

    private fun epubStyleSheets(
        html: String,
        chapter: File,
        root: File,
        cache: MutableMap<File, String>
    ): List<String> = buildList {
        val visited = mutableSetOf<File>()
        val rootPrefix = root.canonicalPath.trimEnd(File.separatorChar) + File.separator
        fun load(reference: String, parent: File, depth: Int) {
            if (depth > 4 || visited.size >= 24 || reference.isBlank()) return
            val relative = decodeUrl(reference.substringBefore('#').substringBefore('?').trim())
            if (relative.startsWith('/') || ':' in relative || relative.startsWith('\\')) return
            val file = runCatching { File(parent, relative).canonicalFile }.getOrNull() ?: return
            if (!file.canonicalPath.startsWith(rootPrefix) || !file.isFile ||
                file.length() > 512_000 || !visited.add(file)) return
            val css = cache[file] ?: readTextWithCharsetDetection(file).also {
                if (cache.size < 48) cache[file] = it
            }
            cssImport.findAll(css).forEach { match ->
                load(match.groupValues[1], file.parentFile ?: root, depth + 1)
            }
            add(cssImport.replace(css, ""))
        }
        val page = org.jsoup.Jsoup.parse(html)
        for (link in page.select("link[rel=stylesheet][href]")) {
            load(link.attr("href"), chapter.parentFile ?: root, 0)
        }
        for (style in page.select("style")) {
            cssImport.findAll(style.data()).forEach { match ->
                load(match.groupValues[1], chapter.parentFile ?: root, 0)
            }
        }
    }

    private val cssImport = Regex("""(?i)@import\s+(?:url\(\s*)?["']?([^"')\s;]+)["']?\s*\)?[^;]*;""")



    internal fun extractCleanTextFromHtml(html: String): String {
        if (html.isBlank()) return ""
        val document = org.jsoup.Jsoup.parse(html)
        document.select("script, style, head, rt, rp").remove()
        val text = StringBuilder()
        org.jsoup.select.NodeTraversor.traverse(object : org.jsoup.select.NodeVisitor {
            override fun head(node: org.jsoup.nodes.Node, depth: Int) {
                when (node) {
                    is org.jsoup.nodes.TextNode -> text.append(node.wholeText)
                    is org.jsoup.nodes.Element -> if (node.isBlock || node.tagName() == "br") text.append('\n')
                }
            }
            override fun tail(node: org.jsoup.nodes.Node, depth: Int) {
                if (node is org.jsoup.nodes.Element && node.isBlock) text.append('\n')
            }
        }, document.body())
        return text.toString().lineSequence().map { it.trim() }.filter { it.isNotEmpty() }.joinToString("\n\n")
    }

    private fun unescapeHtml(input: String): String {
        var text = input
            .replace("&nbsp;", " ")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&amp;", "&")
            .replace("&quot;", "\"")
            .replace("&apos;", "'")
            .replace("&cent;", "¢")
            .replace("&pound;", "£")
            .replace("&yen;", "¥")
            .replace("&euro;", "€")
            .replace("&copy;", "©")
            .replace("&reg;", "®")

        // Numeric entities
        text = Regex("""&#(\d+);""").replace(text) { match ->
            val code = match.groupValues[1].toIntOrNull()
            if (code != null) code.toChar().toString() else match.value
        }

        // Hex entities
        text = Regex("""&#x([0-9a-fA-F]+);""").replace(text) { match ->
            val code = match.groupValues[1].toIntOrNull(16)
            if (code != null) code.toChar().toString() else match.value
        }

        return text
    }

    internal fun decodeInlineImage(src: String): ByteArray? {
        if (src.startsWith("data:image/svg+xml,", true) && src.length <= 2_000_000)
            return decodeUrl(src.substringAfter(',')).toByteArray()
        if (!src.substringBefore(',').endsWith(";base64", true)) return null
        val payload = src.substringAfter(',', "").takeIf { it.length in 1..(24 * 1024 * 1024) } ?: return null
        return runCatching { android.util.Base64.decode(payload, android.util.Base64.DEFAULT) }.getOrNull()
    }

    private fun decodeUrl(path: String): String {
        return try {
            URLDecoder.decode(path.replace("+", "%2B"), "UTF-8")
        } catch (_: Exception) {
            path
        }
    }

    fun createSampleEpubFile(context: Context, isEpub3: Boolean): File {
        val fileName = if (isEpub3) "sample_epub3.epub" else "sample_epub2.epub"
        val epubFile = File(context.cacheDir, fileName)
        if (epubFile.exists()) epubFile.delete()

        val coverBmp = android.graphics.Bitmap.createBitmap(600, 800, android.graphics.Bitmap.Config.ARGB_8888)
        val canvas = android.graphics.Canvas(coverBmp)
        val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)

        paint.color = if (isEpub3) android.graphics.Color.parseColor("#1E3A8A") else android.graphics.Color.parseColor("#831843")
        canvas.drawRect(0f, 0f, 600f, 800f, paint)

        paint.style = android.graphics.Paint.Style.STROKE
        paint.strokeWidth = 12f
        paint.color = android.graphics.Color.parseColor("#F59E0B")
        canvas.drawRect(24f, 24f, 576f, 776f, paint)

        paint.style = android.graphics.Paint.Style.FILL
        paint.color = android.graphics.Color.WHITE
        paint.textSize = 44f
        paint.textAlign = android.graphics.Paint.Align.CENTER
        canvas.drawText(if (isEpub3) tr("EPUB3 示例图书") else tr("EPUB2 示例图书"), 300f, 360f, paint)

        paint.textSize = 30f
        paint.color = android.graphics.Color.parseColor("#FDE68A")
        canvas.drawText("（含封面图片）", 300f, 440f, paint)

        val coverBytesStream = java.io.ByteArrayOutputStream()
        try { coverBmp.compress(android.graphics.Bitmap.CompressFormat.JPEG, 90, coverBytesStream) }
        finally { coverBmp.recycle() }
        val coverBytes = coverBytesStream.toByteArray()

        val opfXml = if (isEpub3) {
            """<?xml version="1.0" encoding="UTF-8"?>
            <package xmlns="http://www.idpf.org/2007/opf" version="3.0" unique-identifier="pub-id">
              <metadata xmlns:dc="http://purl.org/dc/elements/1.1/">
                <dc:identifier id="pub-id">urn:uuid:12345-epub3</dc:identifier>
                <dc:title>示例 EPUB3 电子书（带封面）</dc:title>
                <dc:creator>测试作者</dc:creator>
              </metadata>
              <manifest>
                <item id="cover-img" href="images/cover.jpg" media-type="image/jpeg" properties="cover-image"/>
                <item id="chap1" href="chap1.xhtml" media-type="application/xhtml+xml"/>
              </manifest>
              <spine>
                <itemref idref="chap1"/>
              </spine>
            </package>""".trimIndent()
        } else {
            """<?xml version="1.0" encoding="UTF-8"?>
            <package xmlns="http://www.idpf.org/2007/opf" version="2.0" unique-identifier="pub-id">
              <metadata xmlns:dc="http://purl.org/dc/elements/1.1/">
                <dc:identifier id="pub-id">urn:uuid:67890-epub2</dc:identifier>
                <dc:title>示例 EPUB2 电子书（带封面）</dc:title>
                <dc:creator>测试作者</dc:creator>
                <meta name="cover" content="cover-image-id"/>
              </metadata>
              <manifest>
                <item id="cover-image-id" href="images/cover.jpg" media-type="image/jpeg"/>
                <item id="chap1" href="chap1.xhtml" media-type="application/xhtml+xml"/>
              </manifest>
              <spine>
                <itemref idref="chap1"/>
              </spine>
            </package>""".trimIndent()
        }

        val containerXml = """<?xml version="1.0"?>
        <container version="1.0" xmlns="urn:oasis:names:tc:opendocument:xmlns:container">
          <rootfiles>
            <rootfile full-path="OEBPS/content.opf" media-type="application/oebps-package+xml"/>
          </rootfiles>
        </container>""".trimIndent()

        val chap1Xhtml = """<?xml version="1.0" encoding="utf-8"?>
        <!DOCTYPE html>
        <html xmlns="http://www.w3.org/1999/xhtml">
        <head><title>第一章 翻页验证与封面显示</title></head>
        <body>
          <h1>第一章 翻页验证与封面显示</h1>
          <p>这是一本专门用于验证 EPUB 封面提取与 3D 仿真翻页效果的测试电子书。</p>
          <p>请观察书架页面是否正确展示了本书的彩色封面，并在阅读界面测试平滑卷曲翻页。</p>
        </body>
        </html>""".trimIndent()

        java.util.zip.ZipOutputStream(FileOutputStream(epubFile)).use { zos ->
            zos.putNextEntry(java.util.zip.ZipEntry("mimetype"))
            zos.write("application/epub+zip".toByteArray(StandardCharsets.UTF_8))
            zos.closeEntry()

            zos.putNextEntry(java.util.zip.ZipEntry("META-INF/container.xml"))
            zos.write(containerXml.toByteArray(StandardCharsets.UTF_8))
            zos.closeEntry()

            zos.putNextEntry(java.util.zip.ZipEntry("OEBPS/content.opf"))
            zos.write(opfXml.toByteArray(StandardCharsets.UTF_8))
            zos.closeEntry()

            zos.putNextEntry(java.util.zip.ZipEntry("OEBPS/chap1.xhtml"))
            zos.write(chap1Xhtml.toByteArray(StandardCharsets.UTF_8))
            zos.closeEntry()

            zos.putNextEntry(java.util.zip.ZipEntry("OEBPS/images/cover.jpg"))
            zos.write(coverBytes)
            zos.closeEntry()
        }

        return epubFile
    }
}
