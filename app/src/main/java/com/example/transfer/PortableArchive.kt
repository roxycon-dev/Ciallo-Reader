package com.example.transfer

import com.example.i18n.tr

import android.content.Context
import android.net.Uri
import androidx.room.withTransaction
import com.example.data.AppDatabase
import com.example.data.ArchiveBudget
import com.example.data.IncomingArtwork
import com.example.data.LibraryStorage
import com.example.data.archiveArtwork
import com.example.data.customCoverFile
import com.example.data.isArtworkColumn
import com.example.data.PrivacyManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest
import java.util.UUID
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

internal object PortableArchive {
    private val imageDirs = setOf("epub_images", "mobi_images", "fb2_images", "docx_images")

    /** Inline tokens carry dimensions after the path; these are metadata, never part of the filename.
     * Only a parser-owned file for this book can be exported as an illustration. */
    private fun exportImage(files: File, token: String, bookId: Int, original: String?, portable: String?,
                            resources: MutableMap<String, File>): String {
        val path = token.substringBefore('|')
        val dimensions = token.substring(path.length)
        if (path.startsWith("https://") || path.startsWith("http://")) return "[IMG:$token]"
        if (path.startsWith("epzip:")) {
            val spec = path.removePrefix("epzip:")
            val location = spec.substringBefore('!')
            if ((original != location && original?.let(LibraryStorage::ownedDocument) == null) ||
                portable.isNullOrBlank() || '!' !in spec) return ""
            return "[IMG:epzip:$portable!${spec.substringAfter('!')}$dimensions]"
        }
        val image = File(path.removePrefix("file://"))
        if (!image.isAbsolute) return ""
        val file = image.canonicalFile
        val parent = file.parentFile ?: return ""
        val family = parent.parentFile ?: return ""
        val relative = when {
            parent == files.canonicalFile && dimensions.isEmpty() && file.extension.lowercase() in
                setOf("jpg", "jpeg", "png", "webp", "gif") -> file.name // Legacy flat illustrations.
            family.name !in imageDirs -> return ""
            family.name == "docx_images" && parent.name == "0" ->
                return "[IMG:@FILES@/docx_images/0/${file.name}$dimensions]"
            parent.name != bookId.toString() -> return ""
            else -> {
                val prefix = family.parentFile ?: return ""
                if (prefix != files.canonicalFile) {
                    val source = if (prefix.name == "inline") prefix.parentFile ?: return "" else prefix
                    val stage = source.parentFile ?: return ""
                    if (source.name != "files" || stage.parentFile != files.canonicalFile ||
                        !stage.name.matches(Regex("(received|restored)_[a-f0-9-]+"))) return ""
                    val location = original?.let { if (it.startsWith("file://")) Uri.parse(it).path else it } ?: return ""
                    if (!File(location).canonicalPath.startsWith(source.path + File.separator)) return ""
                }
                "${family.name}/$bookId/${file.name}"
            }
        }
        if (!file.isFile) return ""
        resources["files/$relative"] = file
        return "[IMG:@FILES@/$relative$dimensions]"
    }

    suspend fun estimate(context:Context,selection:ExportSelection):TransferEstimate=withContext(Dispatchers.IO) {
        val db = AppDatabase.getDatabase(context)
        val sql = db.openHelper.writableDatabase
        val access = db.withTransaction {
            ArchiveAccess(sql, selection.protectedAuthorized,
                context.getSharedPreferences("novel_reader_prefs",0).getBoolean("favorites_protected",false))
        }
        val books = if (TransferCategory.BOOKS in selection.categories) access.books else emptyList()
        val paths=linkedSetOf<String>();var bytes=0L;val warnings=mutableListOf<String>()
        for(book in books) {
            currentCoroutineContext().ensureActive()
            customCoverFile(context.filesDir, book.stringOrNull("customCoverUri"))?.let { paths.add(it.absolutePath) }
            listOf("filePath","coverUri").mapNotNull(book::stringOrNull).filter {it.isNotBlank()}.forEach(paths::add)
            sql.query("SELECT content FROM chapters WHERE bookId=?",arrayOf(book.getInt("id"))).use {c ->while(c.moveToNext()){
                val body=c.getString(0);bytes+=body.toByteArray().size
                Regex("\\[IMG:([^]]+)]").findAll(body).forEach {
                    val image = it.groupValues[1].substringBefore('|')
                    if (!image.startsWith("epzip:")) paths.add(image)
                }
            }}
        }
        if(TransferCategory.RESOURCES in selection.categories)context.getSharedPreferences("novel_reader_prefs",0).let {prefs ->
            for(key in listOf("custom_splash_poster_uri","custom_app_background_uri","custom_font_path"))prefs.getString(key,null)?.takeIf {it.isNotBlank()}?.let(paths::add)
        }
        val favorites = if (TransferCategory.FAVORITES in selection.categories && !access.favoritesLocked)
            sql.query("SELECT sourceId,comicId,customCoverPath FROM favorites").use { c ->
                var count = 0
                while (c.moveToNext()) {
                    if ("${c.getString(0)}::${c.getString(1)}" in access.hiddenWorks) continue
                    count++
                    if (!c.isNull(2)) customCoverFile(context.filesDir, c.getString(2))?.let { paths.add(it.absolutePath) }
                }
                count
            } else 0
        for(path in paths) {
            val managed = LibraryStorage.ownedDocument(path)
            if (managed != null) try {
                bytes += LibraryStorage.bytes(context, managed)
            } catch (_: Exception) { warnings.add(tr("部分外部资源暂时无法读取")) }
            else if(path.startsWith("content://"))try {context.contentResolver.openAssetFileDescriptor(Uri.parse(path),"r")?.use { if(it.length>=0)bytes+=it.length else warnings.add(tr("部分外部资源体积将在打包时确认")) }?:warnings.add(tr("部分外部资源暂时无法读取"))}
            catch(_:Exception){warnings.add(tr("部分外部资源暂时无法读取"))}
            else if(!path.startsWith("http")) {
                val file=File(path.removePrefix("file://"))
                if(file.isFile)bytes+=file.length()else if(file.isDirectory)bytes+=file.walkTopDown().filter {it.isFile && !it.name.endsWith(".part") && !it.name.endsWith(".tmp")}.sumOf {it.length()}
                else warnings.add(tr("部分原文件或封面已缺失，将在发送前列出"))
            }
        }
        TransferEstimate(books.size,favorites,bytes,warnings.distinct())
    }

    private val tableCategory = mapOf("books" to TransferCategory.BOOKS, "chapters" to TransferCategory.BOOKS,
        "categories" to TransferCategory.BOOKS, "favorites" to TransferCategory.FAVORITES, "favorite_categories" to TransferCategory.FAVORITES,
        "book_categories" to TransferCategory.BOOKS, "favorite_memberships" to TransferCategory.FAVORITES,
        "bookmarks" to TransferCategory.ANNOTATIONS, "highlights" to TransferCategory.ANNOTATIONS, "god_moments" to TransferCategory.ANNOTATIONS,
        "reading_records" to TransferCategory.HISTORY, "reading_sessions" to TransferCategory.HISTORY,
        "comic_progress" to TransferCategory.HISTORY, "comic_chapter_read" to TransferCategory.HISTORY)

    suspend fun export(context: Context, target: File, selection: ExportSelection, progress: (TransferProgress) -> Unit): File =
        write(context, target, selection, legacy = false, progress = progress)

    suspend fun write(context: Context, target: File, selection: ExportSelection, legacy: Boolean,
                      guarded: Boolean = false, automatic: Boolean = false,
                      progress: (TransferProgress) -> Unit): File = withContext(Dispatchers.IO) {
        require(selection.categories.isNotEmpty()) { tr("请至少选择一类数据") }
        val db = AppDatabase.getDatabase(context); val sql = db.openHelper.writableDatabase
        val stage = File(context.cacheDir, "portable_${UUID.randomUUID()}").apply { mkdirs() }
        val warnings = mutableListOf<String>(); val resources = linkedMapOf<String, File>()
        val documentPages = hashMapOf<String, String>()
        val exportJob = currentCoroutineContext()
        val root = context.filesDir.canonicalPath
        val copyRoot = File(stage, "external").apply { mkdirs() }
        lateinit var originals: Map<Int, String?>
        val payloads = mutableMapOf<Int, String>()
        val counts = linkedMapOf<String, Int>()
        var containsProtected = false
        var containsProtectedFavorites = false
        fun copyManaged(document: Uri, relative: String) {
            val file = ArchiveBudget.destination(copyRoot, relative)
            check(file.parentFile!!.isDirectory || file.parentFile!!.mkdirs())
            check(!file.exists())
            val input = context.contentResolver.openInputStream(document) ?: error(tr("无法读取"))
            input.use { src ->
                file.outputStream().use { out ->
                    ArchiveBudget(512L * 1024 * 1024, 512L * 1024 * 1024, 1).copyEntry(src, out) { exportJob.ensureActive() }
                }
            }
            resources["files/$relative"] = file
        }
        fun managedPayload(path: String, document: Uri, bookId: Int): String {
            val item = LibraryStorage.entry(context, document) ?: error(tr("无法读取"))
            val key = sha256(path.toByteArray()).take(32)
            if (!item.directory) {
                val relative = "external/$key/${File(item.name).name}"
                copyManaged(document, relative)
                return "file://@FILES@/$relative"
            }
            val relative = "comics_managed_$key"
            val children = LibraryStorage.children(context, document)
            val files = children.filterNot { it.directory }.associateBy { it.uri.toString() }
            sql.query("SELECT content FROM chapters WHERE bookId=? ORDER BY chapterOrder", arrayOf(bookId)).use { cursor ->
                while (cursor.moveToNext()) {
                    val page = cursor.getString(0)
                    val child = files[page] ?: error(tr("部分漫画页面缺失，请重新下载后分享"))
                    val entry = "$relative/${File(child.name).name}"
                    if (page !in documentPages) copyManaged(child.uri, entry)
                    documentPages[page] = "@FILES@/$entry"
                }
            }
            children.singleOrNull { it.directory && it.name == "original" }?.let { directory ->
                LibraryStorage.children(context, directory.uri).singleOrNull { !it.directory }?.let { original ->
                    copyManaged(original.uri, "$relative/original/${File(original.name).name}")
                }
            }
            return "@FILES@/$relative"
        }
        fun resource(path: String): String {
            if(path.startsWith("http://") || path.startsWith("https://")) return path
            if(path.startsWith("content://")) {
                val key = sha256(path.toByteArray())
                val file = File(copyRoot, key)
                return try {
                    if(!file.exists()) context.contentResolver.openInputStream(Uri.parse(path))?.use { input ->
                        file.outputStream().use { ArchiveBudget(512L*1024*1024, 512L*1024*1024, 1).copyEntry(input, it) }
                    } ?: error(tr("无法读取"))
                    resources["files/external/$key"] = file
                    "@FILES@/external/$key"
                } catch(e: Exception) { if(e is kotlinx.coroutines.CancellationException) throw e
                    warnings.add("外部资源无法读取：${Uri.parse(path).lastPathSegment ?: "未命名资源"}"); "" }
            }
            val raw = com.example.data.localBookPath(path) ?: return ""
            val file = File(raw)
            if(!file.isAbsolute) return path
            if(!file.exists()) { warnings.add("资源已缺失：${file.name}"); return "" }
            val canonical = file.canonicalPath
            // Only a selected book/favorite may export custom artwork (never an embedded path).
            if (canonical == "$root/custom_covers" || canonical.startsWith("$root/custom_covers/")) return ""
            val relative = if(canonical.startsWith("$root${File.separator}")) file.canonicalFile.relativeTo(context.filesDir.canonicalFile).invariantSeparatorsPath
                else "external/${sha256(canonical.toByteArray())}/${file.name}"
            if(file.isDirectory) file.walkTopDown().filter { it.isFile && !it.name.endsWith(".part") && !it.name.endsWith(".tmp") }.forEach {
                require(it.canonicalPath.startsWith("$canonical${File.separator}")) { tr("资源路径越界") }
                if (!it.canonicalPath.startsWith("$root/custom_covers/"))
                    resources["files/$relative/${it.relativeTo(file).invariantSeparatorsPath}"] = it
            } else resources["files/$relative"] = file
            return (if(path.startsWith("file://")) "file://" else "") + "@FILES@/$relative"
        }
        fun portable(row: JSONObject, includeResources: Boolean): JSONObject {
            row.keys().asSequence().toList().forEach { key -> val value = row.opt(key)
                if(value is String && !ArchiveRows.literalColumn(key)) {
                    if (isArtworkColumn(key)) {
                        val path = if (includeResources) archiveArtwork(context.filesDir, value, resources) else null
                        row.put(key, path ?: JSONObject.NULL)
                        if (includeResources && path == null) warnings.add(tr("部分自定义书封缺失，将使用默认封面"))
                        return@forEach
                    }
                    val document = if (includeResources && key == "filePath" && row.has("contentType"))
                        LibraryStorage.ownedDocument(value) else null
                    val converted = if (document != null) managedPayload(value, document, row.getInt("id"))
                        else if(key in setOf("filePath", "coverUri", "localThumbPath", "coverPath") && includeResources) resource(value)
                        else if (key == "content" && includeResources && documentPages.containsKey(value)) documentPages.getValue(value)
                        else if(key == "content" && includeResources && row.has("bookId")) Regex("\\[IMG:([^]]+)]").replace(value) {
                            val bookId = row.getInt("bookId")
                            exportImage(context.filesDir, it.groupValues[1], bookId, originals[bookId],
                                payloads[bookId], resources)
                        }
                        else value
                    row.put(key, converted.replace(root, "@FILES@"))
                }
            }
            return row
        }
        val gate = com.example.data.ContentMutationGate.mutex
        var locked = false
        try {
            if (guarded) {
                gate.lock()
                locked = true
            }
            progress(TransferProgress(TransferPhase.PREPARING, message = tr("整理所选数据")))
            val rows = File(stage, "database.rows")
            val selectedKeys: Set<String> = db.withTransaction {
                val favoritesProtected = context.getSharedPreferences("novel_reader_prefs", 0).getBoolean("favorites_protected", false)
                val access = ArchiveAccess(sql, selection.protectedAuthorized, favoritesProtected)
                val selectedBooks = access.books
                if (automatic) require(selectedBooks.isNotEmpty()) { tr("没有可备份的公开书籍，已保留上一份备份") }
                val bookIds = access.bookIds
                val shelfIds = hashSetOf<Int>()
                val favoriteIds = hashSetOf<Int>()
                originals = selectedBooks.associate { it.getInt("id") to it.stringOrNull("filePath") }
                val fingerprints = selectedBooks.associate { book -> book.getInt("id") to
                    (ArchiveRows.all(sql,"transfer_identities","localKey=?",arrayOf("books:${book.getInt("id")}")).firstOrNull()?.optString("stableId")
                        ?: bookFingerprint(context, sql, book)) }
                rows.bufferedWriter().use { out ->
                    out.appendLine(JSONObject().put("version", if (legacy) 1 else 2).put("schema", ArchiveRows.SCHEMA).toString())
                    val rankScopes = if (selection.categories.any { it == TransferCategory.BOOKS || it == TransferCategory.FAVORITES }
                        && sql.query("SELECT 1 FROM category_work_order LIMIT 1").use { it.moveToFirst() })
                        ArchiveWorkOrders.exportScopes(sql, access) else emptyMap()
                    val rankCounts = hashMapOf<Pair<String, Int>, Int>()
                    for(table in ArchiveRows.tables) {
                        val category = tableCategory[table]
                        val needsParents = selection.categories.any { it in setOf(TransferCategory.ANNOTATIONS, TransferCategory.HISTORY, TransferCategory.SETTINGS) }
                        if (table !in listOf("category_preferences", "category_work_order") && category !in selection.categories &&
                            !(table in setOf("books", "chapters") && needsParents)) continue
                        if (access.favoritesLocked && table in setOf("favorites", "favorite_categories",
                                "favorite_memberships", "comic_progress", "comic_chapter_read")) continue
                        val order = if (table == "category_work_order") " ORDER BY board,categoryId,rank,workKey" else ""
                        sql.query("SELECT * FROM `$table`$order").use { c -> while(c.moveToNext()) {
                            currentCoroutineContext().ensureActive()
                            val row = ArchiveRows.row(c)
                            if (table == "category_work_order") {
                                val scope = row.getString("board") to row.getInt("categoryId")
                                val selected = if (scope.first == "SHELF") TransferCategory.BOOKS else TransferCategory.FAVORITES
                                if (selected !in selection.categories || row.getString("workKey") !in rankScopes[scope].orEmpty()) continue
                                // Compact exported ranks; a gap must not reveal a private member.
                                row.put("rank", rankCounts.getOrDefault(scope, 0))
                                rankCounts[scope] = row.getInt("rank") + 1
                            }
                            if (table == "books" && row.getInt("id") !in bookIds) continue
                            if (table in setOf("chapters", "bookmarks", "highlights", "reading_records", "reading_sessions", "book_categories")
                                && !row.isNull("bookId") && row.getInt("bookId") !in bookIds) continue
                            if (table in setOf("reading_records", "reading_sessions") && access.hideUnlinkedRecord(row)) continue
                            if (table in setOf("favorites", "favorite_memberships", "comic_progress", "comic_chapter_read") && access.hideOnline(row)) continue
                            if (table == "categories") {
                                if (row.getInt("id") in access.hiddenCategories) continue
                                if (row.getInt("isProtected") != 0) containsProtected = true
                                if (row.getString("name") != com.example.data.DEFAULT_CATEGORY) shelfIds.add(row.getInt("id"))
                            }
                            if (table == "favorite_categories" && row.getString("name") != com.example.data.DEFAULT_CATEGORY)
                                favoriteIds.add(row.getInt("id"))
                            val favoritePrefs = table == "category_preferences" && row.getString("board") == "FAVORITES"
                            if (table == "category_preferences") {
                                if (favoritePrefs) {
                                    if (access.favoritesLocked || TransferCategory.FAVORITES !in selection.categories) continue
                                } else {
                                    if (TransferCategory.BOOKS !in selection.categories) continue
                                }
                                val validIds = if (favoritePrefs) favoriteIds else shelfIds
                                val preferred = row.getInt("preferredId")
                                if (preferred > 0 && preferred !in validIds) row.put("preferredId", -1)
                                if (row.getInt("activeId") !in validIds) row.put("activeId", 0)
                            }
                            if(table == "god_moments") {
                                val id = row.getString("bookId")
                                if(id in access.hiddenWorks) continue
                                val local = id.removePrefix("local_").toIntOrNull()
                                if(local != null && local !in bookIds) continue
                                if("::" in id && access.favoritesLocked) continue
                                if("::" in id && favoritesProtected) { containsProtected=true;containsProtectedFavorites=true }
                            }
                            if (favoritesProtected && (favoritePrefs || table in setOf("favorites", "favorite_categories",
                                    "favorite_memberships", "comic_progress", "comic_chapter_read"))) {
                                containsProtected = true
                                containsProtectedFavorites = true
                            }
                            if(table == "books" && TransferCategory.HISTORY !in selection.categories) {
                                row.put("currentChapterIndex",0).put("scrollOffset",0).put("lastReadTime",0).put("isFinished",0)
                            }
                            val parent = table in setOf("books", "chapters") && TransferCategory.BOOKS !in selection.categories
                            if(parent && table == "books") row.put("filePath", "").put("coverUri", JSONObject.NULL).put("category", com.example.data.DEFAULT_CATEGORY)
                            if(parent && table == "chapters") row.put("content", "")
                            portable(row, !parent)
                            if (table == "books") payloads[row.getInt("id")] = row.optString("filePath")
                            val envelope = JSONObject().put("table",table).put("row",row)
                            if (table == "books") {
                                envelope.put("identity", fingerprints.getValue(row.getInt("id"))).put("parentOnly", parent)
                                // Only a parent-only merge needs a version check. A full package
                                // already carries the chapters used for compatibility checks.
                                if (parent) envelope.put("bodyVersion", chapterVersion(sql, row.getInt("id")))
                            }
                            out.appendLine(envelope.toString()); counts[table] = (counts[table] ?: 0)+1
                        } }
                    }
                }
                selectedBooks.mapNotNullTo(hashSetOf()) { book ->
                    if (access.favoritesLocked && book.workKey() != null) null else book.workKey() ?: book.getString("id")
                }
            }
            val settings = PortableSettings.export(context, selection, selectedKeys, warnings)
            // Resources selected separately control background/font assets, not book payload files.
            if(TransferCategory.RESOURCES in selection.categories) settings.optJSONObject("novel_reader_prefs")?.let { prefs ->
                for(key in listOf("custom_splash_poster_uri","custom_app_background_uri","custom_font_path")) prefs.optJSONObject(key)?.let { item -> item.put("value",resource(item.getString("value"))) }
            } else settings.optJSONObject("novel_reader_prefs")?.let { prefs ->
                listOf("custom_splash_poster_uri","custom_app_background_uri","custom_font_path").forEach(prefs::remove)
            }
            val settingsFile = if (legacy) settings.optJSONObject("novel_reader_prefs") ?: JSONObject() else settings
            File(stage,"settings.json").writeText(settingsFile.toString())
            val entries = linkedMapOf("database.rows" to rows, "settings.json" to File(stage,"settings.json")).apply { putAll(resources) }
            if (locked) {
                // Pin immutable resources before releasing the gate. Concurrent deletion unlinks
                // the live name, but cannot invalidate a snapshot while hashing or compressing.
                val pinned = File(stage, "snapshot").apply { check(mkdirs()) }
                resources.entries.forEachIndexed { i, (name, source) ->
                    currentCoroutineContext().ensureActive()
                    val pin = File(pinned, i.toString())
                    runCatching { android.system.Os.link(source.path, pin.path) }
                    if (!pin.isFile) source.copyTo(pin)
                    entries[name] = pin
                }
                gate.unlock()
                locked = false
            }
            val manifestEntries = JSONArray(); var expanded = 0L
            for((name,file) in entries) {
                currentCoroutineContext().ensureActive()
                require(file.length() <= 512L*1024*1024) { "单个资源超过 512MiB：${file.name}" }
                expanded += file.length(); require(expanded <= MAX_ARCHIVE_BYTES && entries.size < 50000) { tr("所选数据超过 4GiB 或文件过多") }
                manifestEntries.put(JSONObject().put("path", name).put("size", file.length()).put("sha256", fileHash(file)))
            }
            val manifest = JSONObject().put("format","ciallo-transfer").put("version",2).put("schema",ArchiveRows.SCHEMA)
                .put("packageId", UUID.randomUUID().toString()).put("createdAt",System.currentTimeMillis())
                .put("categories",JSONArray(selection.categories.map { it.name })).put("counts",JSONObject(counts))
                .put("expandedBytes",expanded).put("entries",manifestEntries).put("warnings",JSONArray(warnings.distinct()))
                .put("containsProtected",containsProtected).put("protectedFavorites", containsProtectedFavorites)
            require(manifest.toString().toByteArray().size <= 8*1024*1024) { tr("清单过大") }
            target.parentFile?.mkdirs()
            val temporary = File(target.parentFile,"${target.name}.tmp")
            try { ZipOutputStream(temporary.outputStream().buffered()).use { zip ->
                if (!legacy) {
                    zip.putNextEntry(ZipEntry("manifest.json")); zip.write(manifest.toString().toByteArray()); zip.closeEntry()
                }
                var done = 0L
                for((name,file) in entries) { zip.putNextEntry(ZipEntry(name)); file.inputStream().use { input ->
                    val buffer = ByteArray(64*1024)
                    while(true) { currentCoroutineContext().ensureActive(); val n=input.read(buffer); if(n<0) break
                        zip.write(buffer,0,n); done+=n; progress(TransferProgress(TransferPhase.PREPARING,done,expanded,message=tr("打包所选内容"))) }
                }; zip.closeEntry() }
            }; check(temporary.renameTo(target)) { "数据包保存失败" } } finally { temporary.delete() }
            target
        } finally {
            if (locked) gate.unlock()
            stage.deleteRecursively()
        }
    }

    internal fun bookFingerprint(context: Context, db: androidx.sqlite.db.SupportSQLiteDatabase, book: JSONObject): String {
        val source = book.stringOrNull("sourceId"); val id = book.stringOrNull("comicId")
        if(source != null && id != null) return "online:" + sha256("$source\u0000$id".toByteArray())
        originalFileFingerprint(context,book)?.let {return it}
        val path = book.optString("filePath").removePrefix("file://")
        val file = File(path)
        val digest=MessageDigest.getInstance("SHA-256")
        if(file.isDirectory) file.walkTopDown().filter { it.isFile }.sortedBy { it.relativeTo(file).invariantSeparatorsPath }.forEach {
            digest.update(it.relativeTo(file).invariantSeparatorsPath.toByteArray()); digest.update(fileHash(it).toByteArray())
        } else db.query("SELECT chapterOrder,title,content FROM chapters WHERE bookId=? ORDER BY chapterOrder",arrayOf(book.getInt("id"))).use { c ->
            while(c.moveToNext()) for(i in 0..2) { digest.update(c.getString(i).replace(context.filesDir.absolutePath,"@FILES@").toByteArray()); digest.update(0.toByte()) }
        }
        // Empty/unavailable books must not all collapse to a single identity.
        digest.update(book.getString("contentType").toByteArray())
        if(book.optInt("totalChapters")==0) digest.update((book.optString("title")+"\u0000"+book.optString("author")+"\u0000"+path).toByteArray())
        return "body:"+digest.digest().hex()
    }

    internal fun originalFileFingerprint(context:Context,book:JSONObject):String? {
        val raw = book.optString("filePath")
        val managed = LibraryStorage.ownedDocument(raw)
        if (managed != null && book.optString("contentType") == "COMIC") return null
        LibraryStorage.importDigest(raw)?.let { return "file:$it" }
        val path = book.optString("filePath").let { com.example.data.localBookPath(it) ?: it }
        return try {
            if(path.startsWith("content://")) context.contentResolver.openInputStream(managed ?: Uri.parse(path))?.use { input ->
                val digest=MessageDigest.getInstance("SHA-256");val buffer=ByteArray(64*1024)
                while(true){val n=input.read(buffer);if(n<0)break;digest.update(buffer,0,n)}
                "file:"+digest.digest().hex()
            } else File(path).takeIf { it.isFile }?.let { file ->
                val digest = file.nameWithoutExtension.takeIf {
                    file.parentFile == File(context.filesDir, "imports") && it.matches(com.example.data.ImportIndex.DIGEST)
                }
                "file:" + (digest ?: fileHash(file))
            }
        } catch(_:Exception){null}
    }

    internal fun chapterVersion(db:androidx.sqlite.db.SupportSQLiteDatabase,bookId:Int):String {
        val digest=MessageDigest.getInstance("SHA-256")
        db.query("SELECT chapterOrder,title,content FROM chapters WHERE bookId=? ORDER BY chapterOrder",arrayOf(bookId)).use {c ->while(c.moveToNext()) {
            digest.update(c.getString(0).toByteArray());digest.update(0.toByte());digest.update(c.getString(1).toByteArray());digest.update(0.toByte())
            digest.update(Regex("\\[IMG:([^]]+)]").replace(c.getString(2),"[IMG]").toByteArray());digest.update(0.toByte())
        }}
        return digest.digest().hex()
    }

    internal data class Extracted(val directory: File, val preview: ArchivePreview, val settings: JSONObject, val schema: Int)
    suspend fun inspect(context: Context, archive: File): ArchivePreview = withContext(Dispatchers.IO) {
        extract(context,archive, forImport = false).let { try { it.preview } finally { it.directory.deleteRecursively() } }
    }
    internal suspend fun extract(context: Context, archive: File, forImport: Boolean = true): Extracted {
        require(archive.isFile && archive.length() in 1..MAX_ARCHIVE_BYTES) { tr("文件为空或超过容量限制") }
        val stage=File(context.filesDir,"received_${UUID.randomUUID()}").apply { mkdirs() }
        try {
            val seen=hashSetOf<String>(); val budget=ArchiveBudget(512L*1024*1024,MAX_ARCHIVE_BYTES,50000)
            ZipInputStream(archive.inputStream().buffered()).use { zip -> while(true) {
                currentCoroutineContext().ensureActive(); val entry=zip.nextEntry ?: break
                require(entry.name.length <= 1024 && seen.add(entry.name) && seen.size <= 50000) { tr("压缩包包含重复或过多条目") }
                require(entry.name in setOf("manifest.json","database.rows","settings.json") || entry.name.startsWith("files/")) { tr("不是 Ciallo 数据包") }
                val file=ArchiveBudget.destination(stage,entry.name)
                if(!entry.isDirectory) {
                    file.parentFile?.mkdirs()
                    require(stage.usableSpace > 8L*1024*1024) { tr("存储空间不足") }
                    file.outputStream().use { budget.copyEntry(zip,it) }
                }; zip.closeEntry()
            } }
            val settingsFile=File(stage,"settings.json"); require(settingsFile.isFile && settingsFile.length()<=8*1024*1024) { tr("设置文件缺失或过大") }
            val rows=File(stage,"database.rows"); require(rows.isFile)
            val manifestFile=File(stage,"manifest.json")
            val manifest=if(manifestFile.isFile) { require(manifestFile.length()<=8*1024*1024); JSONObject(manifestFile.readText()) } else null
            val header = rows.bufferedReader().use { JSONObject(requireNotNull(ArchiveRows.boundedLine(it))) }
            val schemaVersion = header.getInt("schema")
            if (manifest == null) require(header.getInt("version") == 1 && schemaVersion in setOf(12, 14, ArchiveRows.SCHEMA))
            else require(header.getInt("version") == 2 && schemaVersion == manifest.getInt("schema"))
            val rawSettings=JSONObject(settingsFile.readText())
            val settings=if(manifest==null) JSONObject().put("novel_reader_prefs",JSONObject().apply {
                rawSettings.keys().forEach { key -> if(com.example.data.BackupArchive.settingType(key)!=null && key!="favorites_protected" && com.example.data.BackupArchive.safeSetting(key)) put(key,rawSettings.get(key)) }
            }) else rawSettings
            var expanded=0L
            if(manifest!=null) {
                require(manifest.getString("format")=="ciallo-transfer" && manifest.getInt("version")==2 && manifest.getInt("schema") in 13..ArchiveRows.SCHEMA) { tr("不支持的数据版本，请升级应用") }
                require(manifest.getString("packageId").matches(Regex("[a-f0-9-]{36}"))) { tr("数据包标识错误") }
                val listed=hashSetOf<String>(); val entries=manifest.getJSONArray("entries")
                for(i in 0 until entries.length()) {
                    currentCoroutineContext().ensureActive(); val entry=entries.getJSONObject(i); val name=entry.getString("path")
                    require(name!="manifest.json" && listed.add(name))
                    val file=ArchiveBudget.destination(stage,name)
                    require(file.isFile && file.length()==entry.getLong("size") && fileHash(file)==entry.getString("sha256")) { "数据包校验失败：$name" }
                    expanded+=file.length()
                }
                require(listed==seen-setOf("manifest.json") && expanded==manifest.getLong("expandedBytes")) { tr("数据包清单不完整") }
            } else expanded=stage.walkTopDown().filter { it.isFile }.sumOf { it.length() }
            PortableSettings.validate(settings)
            val sql=AppDatabase.getDatabase(context).openHelper.writableDatabase
            val schemas=ArchiveRows.tables.associateWith { table -> sql.query("PRAGMA table_info(`$table`)").use { c -> buildMap {
                while(c.moveToNext()) put(c.getString(1), c.getString(2) to (c.getInt(3)!=0))
            } } }
            val counts=linkedMapOf<String,Int>(); val bookIds=hashSetOf<Int>(); val references=hashSetOf<Int>()
            val protectedFavorites=manifest?.optBoolean("protectedFavorites") ?: rawSettings.optJSONObject("favorites_protected")?.optBoolean("value",false) ?: false
            var protected=(manifest?.optBoolean("containsProtected") ?: false) || protectedFavorites
            val categoryRefs = ArchiveCategoryReferences()
            // The importer must process parents before relations, independent of ZIP row
            // order. Keep the large chapter bodies out of every subsequent metadata pass.
            val metadata = if (forImport && schemaVersion >= ArchiveRows.MULTI_CATEGORY_SCHEMA)
                File(stage, "metadata.rows").bufferedWriter() else null
            metadata.use { writer ->
                ArchiveRows.forEach(rows, metadata = writer) { table,row,_ ->
                    val schema=schemas.getValue(table)
                    require(com.example.data.compatibleReaderColumns(table, row.keys().asSequence().toSet(), schema.keys)) { tr("数据字段与当前版本不兼容") }
                    schema.forEach { (key,type) -> val value=row.opt(key) ?: JSONObject.NULL
                        require(value!=JSONObject.NULL || !type.second) { tr("必填数据为空") }
                        require(value==JSONObject.NULL || when(type.first) { "TEXT" -> value is String; "INTEGER" -> value is Int || value is Long; "REAL" -> value is Number && value.toDouble().isFinite(); else -> false })
                        if (value is String && isArtworkColumn(key)) IncomingArtwork.checkedName(value)
                        if(value is String && !ArchiveRows.literalColumn(key) && "@FILES@" in value) {
                            // Literal portable paths are checked again after relocation.
                            require(!value.contains("@FILES@/../") && !value.contains("@FILES@\\..\\")) { tr("资源路径越界") }
                            if(key in setOf("filePath","coverUri","localThumbPath","coverPath")) {
                                val relative=value.removePrefix("file://").removePrefix("@FILES@/")
                                ArchiveBudget.destination(File(stage,"files"),relative)
                            }
                        }
                    }
                    categoryRefs.accept(table, row)
                    if(table=="books") require(bookIds.add(row.getInt("id"))) { tr("重复书籍标识") }
                    if(table in setOf("chapters","bookmarks","highlights","book_categories") || table in setOf("reading_records","reading_sessions") && !row.isNull("bookId")) references.add(row.getInt("bookId"))
                    if(table in setOf("reading_records","reading_sessions")) require(row.getLong("durationSeconds") in 0..172800) { tr("阅读时长超出合理范围") }
                    if(table=="reading_sessions")require(row.getLong("endTimeMs")>=row.getLong("startTimeMs") && row.getInt("startHour") in 0..23)
                    if(table=="chapters") require(row.getString("content").length<=256000)
                    if(table=="categories" && row.getInt("isProtected")!=0) protected=true
                    counts[table]=(counts[table]?:0)+1
                }
            }
            categoryRefs.validate()
            require(references.all { it in bookIds }) { tr("数据包含缺失的关联书籍") }
            val categories=manifest?.getJSONArray("categories")?.let { a -> (0 until a.length()).map { TransferCategory.valueOf(a.getString(it)) }.toSet() } ?: TransferCategory.entries.toSet()
            if(manifest!=null) require(counts==manifest.getJSONObject("counts").let { obj -> obj.keys().asSequence().associateWith { obj.getInt(it) } }) { tr("数据数量与清单不符") }
            val warnings=manifest?.optJSONArray("warnings")?.let { a -> (0 until a.length()).map { a.getString(it) } } ?: listOf(com.example.i18n.tr("旧版 ZIP：缺少完整性校验信息清单，将按兼容方式导入"))
            return Extracted(stage,ArchivePreview(manifest?.getString("packageId") ?: fileHash(archive),if(manifest==null)1 else 2,counts,expanded,categories,warnings,protected,protectedFavorites),settings,schemaVersion)
        } catch(e: Exception) { stage.deleteRecursively(); throw e }
    }
}
