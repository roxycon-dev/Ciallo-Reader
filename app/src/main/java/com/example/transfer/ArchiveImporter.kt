package com.example.transfer

import com.example.i18n.tr

import android.content.Context
import androidx.room.withTransaction
import androidx.sqlite.db.SupportSQLiteDatabase
import com.example.data.AppDatabase
import com.example.data.IncomingArtwork
import com.example.data.isArtworkColumn
import com.example.data.validCustomCover
import com.example.data.PrivacyManager
import com.example.data.favorite.novelBookmarkOffsets
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File

internal object ArchiveImporter {
    suspend fun import(context: Context, archive: File, mode: ImportMode, progress: (TransferProgress) -> Unit): ImportResult {
        progress(TransferProgress(TransferPhase.VERIFYING,message=tr("检查数据完整性")))
        return importExtracted(context, PortableArchive.extract(context, archive), mode, false, progress)
    }

    suspend fun importExtracted(context: Context, extracted: PortableArchive.Extracted, mode: ImportMode,
        emptyOnly: Boolean, progress: (TransferProgress) -> Unit): ImportResult {
        val stage=extracted.directory; val preview=extracted.preview
        val db=AppDatabase.getDatabase(context); val sql=db.openHelper.writableDatabase
        val artwork = IncomingArtwork(context.filesDir, File(stage, "files"))
        var prepared=false; var finished=false
        var chapterIndex:IncomingChapterIndex?=null
        try {
            if(mode==ImportMode.MERGE && ArchiveRows.all(sql,"transfer_receipts","packageId=?",arrayOf(preview.packageId)).isNotEmpty())
                return ImportResult(0,0,preview.counts.values.sum(),listOf(com.example.i18n.tr("这份数据已导入，无需重复接收")))
            require(!preview.containsProtected || PrivacyManager(context).isEnabled()) { tr("请先在接收设备设置隐私 PIN，再导入受保护内容") }
            require(context.filesDir.usableSpace > preview.expandedBytes.coerceAtMost(64L*1024*1024)+16L*1024*1024) { tr("空间不足以创建恢复快照") }
            val rows=File(stage,"database.rows"); val files=File(stage,"files").absolutePath
            val metadata = File(stage, "metadata.rows").takeIf { it.isFile } ?: rows
            val incomingIndex=IncomingChapterIndex(stage,rows,context,metadata);chapterIndex=incomingIndex
            val bookIds=linkedMapOf<Int,Int>(); val chapterIds=linkedMapOf<Int,Int>(); val bookIdentities=hashMapOf<Int,String>()
            var added=0; var merged=0; var skipped=0
            val warnings=preview.warnings.toMutableList()
            val existingBooks = if (mode == ImportMode.MERGE) ArchiveRows.all(sql,"books").toMutableList() else mutableListOf()
            val existingFingerprints=existingBooks.groupBy { PortableArchive.bookFingerprint(context,sql,it) }.mapValues {it.value.toMutableList()}.toMutableMap()
            val localBodies=hashMapOf<Int,String?>()
            val localOriginals=hashMapOf<Int,String?>()
            val insertedOrigins=hashMapOf<Int,Int>()
            val bodyFingerprint=BookBodyFingerprint(context)
            fun online(book:JSONObject)=book.stringOrNull("sourceId")!=null && book.stringOrNull("comicId")!=null
            val total=preview.counts.values.sum().toLong(); var completed=0L
            // No cancellation across the commit boundary: a cancellation is observed before it, or after a complete commit.
            withContext(NonCancellable) {
                db.withTransaction {
                    if (emptyOnly) require(!sql.query("SELECT 1 FROM books LIMIT 1").use { it.moveToFirst() }) {
                        tr("书架已有新书，已取消自动恢复")
                    }
                    // Journal the same snapshot the import mutates, including both membership tables.
                    ImportJournal.prepare(context,sql,stage.name,mode==ImportMode.REPLACE,transactional = true)
                    prepared = true
                    val chosen = preview.categories
                    val shelfChosen = TransferCategory.BOOKS in chosen
                    val favoritesChosen = TransferCategory.FAVORITES in chosen
                    val categories = ArchiveCategoryMerge(sql)
                    val access = if (mode == ImportMode.MERGE) ArchiveAccess(sql, false,
                        context.getSharedPreferences("novel_reader_prefs", 0).getBoolean("favorites_protected", false)) else null
                    val protectedBooks = if (access == null) emptySet() else existingBooks.map { it.getInt("id") }.toSet() - access.bookIds
                    val localRanks = ArchiveWorkOrders(db = sql, merge = mode == ImportMode.MERGE)
                    val acceptedFavorites = hashSetOf<Pair<String, String>>()
                    fun favoriteKey(row: JSONObject) = row.getString("sourceId") to row.getString("comicId")
                    if(mode==ImportMode.REPLACE) {
                        if (shelfChosen) sql.execSQL("DELETE FROM category_preferences WHERE board='SHELF'")
                        if (favoritesChosen) sql.execSQL("DELETE FROM category_preferences WHERE board='FAVORITES'")
                        if (shelfChosen) sql.execSQL("DELETE FROM category_work_order WHERE board='SHELF'")
                        if (favoritesChosen) sql.execSQL("DELETE FROM category_work_order WHERE board='FAVORITES'")
                        ArchiveRows.tables.asReversed().filter { table -> when(table) {
                            "category_preferences", "category_work_order" -> false
                            "books","chapters","categories","book_categories" -> shelfChosen
                            "favorites","favorite_categories","favorite_memberships" -> favoritesChosen
                            "bookmarks","highlights","god_moments" -> TransferCategory.ANNOTATIONS in chosen || TransferCategory.BOOKS in chosen
                            else -> TransferCategory.HISTORY in chosen || TransferCategory.BOOKS in chosen
                        } }.forEach { sql.execSQL("DELETE FROM `$it`") }
                        sql.execSQL("DELETE FROM transfer_receipts"); sql.execSQL("DELETE FROM transfer_identities")
                    }
                    fun portablePath(path:String):Boolean = path.startsWith("http://") || path.startsWith("https://") || path.isBlank() ||
                        runCatching {File(path.removePrefix("file://")).canonicalPath.startsWith(File(files).canonicalPath+File.separator)}.getOrDefault(false)
                    val payloads = mutableMapOf<Int, String>()
                    val relocatedImages = mutableMapOf<String, File>()
                    fun moveImage(token: String, original: Int): String {
                        val spec = token.substringBefore('|')
                        val dimensions = token.substring(spec.length)
                        if (spec.startsWith("https://") || spec.startsWith("http://")) return "[IMG:$token]"
                        if (spec.startsWith("epzip:")) {
                            val location = spec.removePrefix("epzip:").substringBefore('!')
                            if (location != payloads[original] || !portablePath(location) || '!' !in spec) return ""
                            return "[IMG:$token]"
                        }
                        if (!portablePath(spec)) return ""
                        val image = File(spec.removePrefix("file://"))
                        val dir = image.parentFile ?: return ""
                        val family = dir.parentFile ?: return ""
                        if (family.name !in setOf("epub_images", "docx_images", "mobi_images", "fb2_images"))
                            return if (image.parentFile == File(files) && dimensions.isEmpty()) "[IMG:$token]" else ""
                        if (family.parentFile != File(files)) return ""
                        if (family.name == "docx_images" && dir.name == "0") return "[IMG:$token]"
                        if (dir.name != original.toString()) return ""
                        val mapped = bookIds[original] ?: return ""
                        val next = relocatedImages.getOrPut(image.path) {
                            if (!image.isFile) return ""
                            // Use a distinct tree so remapping 2→3 never clobbers incoming book 3.
                            val target = File(files, "inline/${family.name}/$mapped/${image.name}")
                            check(target.parentFile!!.isDirectory || target.parentFile!!.mkdirs())
                            check(!target.exists() && image.renameTo(target)) { tr("无法恢复书内插图") }
                            target
                        }
                        return "[IMG:${next.absolutePath}$dimensions]"
                    }
                    fun relocated(row: JSONObject): JSONObject {
                        row.keys().asSequence().toList().forEach { key -> (row.opt(key) as? String)?.let { text ->
                            // Install only for accepted rows, after merge conflict resolution.
                            if (isArtworkColumn(key) || ArchiveRows.literalColumn(key)) return@let
                            var value=text.replace("@FILES@",files)
                            if(key in setOf("filePath","coverUri","localThumbPath","coverPath") && !portablePath(value))value=""
                            if(key=="content" && row.has("bookId"))
                                value = Regex("\\[IMG:([^]]+)]").replace(value) { moveImage(it.groupValues[1], row.getInt("bookId")) }
                            row.put(key,value)
                        } }; return row
                    }
                    fun same(table: String, where: String, args: Array<out Any?>): JSONObject? = ArchiveRows.all(sql,table,where,args).firstOrNull()
                    fun bookArtwork(row: JSONObject, old: JSONObject?): String? {
                        val local = old?.let { validCustomCover(context.filesDir, it.stringOrNull("customCoverUri")) }
                        if (local != null) return local
                        if (mode == ImportMode.MERGE && online(row) && row.getString("contentType") == "COMIC") {
                            // An incoming chapter joins the local work, not a second cover group.
                            val args = arrayOf(row.getString("sourceId"), row.getString("comicId"))
                            val where = "sourceId=? AND comicId=? AND contentType='COMIC'"
                            sql.query("SELECT customCoverUri FROM books WHERE $where AND customCoverUri IS NOT NULL ORDER BY addedTime DESC, id DESC", args).use { c ->
                                while (c.moveToNext()) validCustomCover(context.filesDir, c.getString(0))?.let { return it }
                            }
                            val incoming = artwork.install(row.stringOrNull("customCoverUri")) ?: return null
                            sql.execSQL("UPDATE books SET customCoverUri=? WHERE $where", arrayOf(incoming, *args))
                            return incoming
                        }
                        return artwork.install(row.stringOrNull("customCoverUri"))
                    }
                    fun putIdentity(key: String,id: String) = ArchiveRows.insert(sql,"transfer_identities",JSONObject().put("localKey",key).put("stableId",id),true)
                    fun dayKey(row:JSONObject)=listOf(row.stringOrNull("bookId")?:"null",row.getString("bookTitle"),row.getString("dateStr"))
                    val localDaily=ArchiveRows.all(sql,"reading_records").groupBy(::dayKey).mapValues { it.value.sumOf { row -> row.getLong("durationSeconds") } }
                    val localSessions=ArchiveRows.all(sql,"reading_sessions").groupBy(::dayKey).mapValues { it.value.sumOf { row -> row.getLong("durationSeconds") } }
                    val order=listOf("categories","favorite_categories","books","chapters","favorites","comic_progress","comic_chapter_read","bookmarks","highlights","god_moments","reading_sessions")
                    for(table in order.filter { it in preview.counts }) ArchiveRows.forEach(if (table == "chapters") rows else metadata, table) { _,raw,envelope ->
                        val row=relocated(raw); completed++
                        if(table in setOf("chapters","bookmarks","highlights","reading_sessions") && !row.isNull("bookId") && row.getInt("bookId") !in bookIds) {
                            skipped++;return@forEach
                        }
                        progress(TransferProgress(TransferPhase.IMPORTING,completed,total,message="合并${tableLabel(table)}"))
                        when(table) {
                            "categories", "favorite_categories" -> {
                                val allowed = if (table == "categories") shelfChosen else favoritesChosen && access?.favoritesLocked != true
                                if (!allowed) skipped++
                                else if (categories.category(table, row)) added++ else merged++
                            }
                            "books" -> {
                                if (access != null && row.workKey() in access.hiddenWorks) {
                                    skipped++
                                    return@forEach
                                }
                                val original=row.getInt("id")
                                val identity=envelope.optString("identity").takeIf { it.isNotBlank() } ?: run {
                                    val source=row.stringOrNull("sourceId");val remote=row.stringOrNull("comicId")
                                    val payload=File(row.optString("filePath").removePrefix("file://"))
                                    when { source!=null && remote!=null -> "online:"+sha256("$source\u0000$remote".toByteArray())
                                        payload.exists() -> PortableArchive.bookFingerprint(context,sql,row)
                                        else -> incomingIndex.bodyIdentity(original,row.getString("contentType")) }
                                }
                                val originalFile=if(mode == ImportMode.REPLACE || online(row))null else PortableArchive.originalFileFingerprint(context,row)
                                val incomingBody by lazy {incomingIndex.contentIdentity(original,row.getString("contentType"))}
                                val mapped=if(mode==ImportMode.MERGE) ArchiveRows.all(sql,"transfer_identities","stableId=? AND localKey LIKE 'books:%'",arrayOf(identity)).mapNotNull {
                                    it.optString("localKey").removePrefix("books:").toIntOrNull()?.let {id ->same("books","id=?",arrayOf(id))}
                                } else emptyList()
                                val candidates=if(mode==ImportMode.MERGE)mapped+existingFingerprints[identity].orEmpty()+existingFingerprints[originalFile].orEmpty()+
                                    (if(online(row))ArchiveRows.all(sql,"books","sourceId=? AND comicId=?",arrayOf(row.getString("sourceId"),row.getString("comicId")))else emptyList())else emptyList()
                                val old=candidates.firstOrNull {
                                    if (row.getString("contentType") == "COMIC" && online(row) &&
                                        row.stringOrNull("comicChapterId") != it.stringOrNull("comicChapterId")) return@firstOrNull false
                                    if(envelope.optBoolean("parentOnly")) envelope.optString("bodyVersion").let { version -> version.isBlank() || version==PortableArchive.chapterVersion(sql,it.getInt("id")) }
                                    else insertedOrigins[it.getInt("id")]?.let {previous ->incomingIndex.compatibleIncoming(original,previous)}
                                        ?:incomingIndex.compatible(sql,original,it.getInt("id"))
                                } ?: if(mode==ImportMode.MERGE && !online(row) && !envelope.optBoolean("parentOnly") && incomingBody!=null) existingBooks.firstOrNull { local ->
                                    val localId=local.getInt("id")
                                    !online(local) && local.getString("contentType")==row.getString("contentType") &&
                                        (originalFile==null || localOriginals.getOrPut(localId){PortableArchive.originalFileFingerprint(context,local)}==null) &&
                                        localBodies.getOrPut(localId){bodyFingerprint.local(sql,localId,local.getString("contentType"))}==incomingBody
                                } else null
                                if (old != null && old.getInt("id") in protectedBooks) {
                                    skipped++
                                    return@forEach
                                }
                                if(old==null && envelope.optBoolean("parentOnly")) {
                                    warnings.add(com.example.i18n.archiveMissingBook(row.getString("title")))
                                    skipped++;return@forEach
                                }
                                if(old!=null) {
                                    val id=old.getInt("id"); bookIds[original]=id
                                    if (!envelope.optBoolean("parentOnly") && TransferCategory.BOOKS in preview.categories) {
                                        val cover = bookArtwork(row, old)
                                        if (cover != null && cover != old.stringOrNull("customCoverUri"))
                                            sql.execSQL("UPDATE books SET customCoverUri=? WHERE id=?", arrayOf(cover, id))
                                    }
                                    if(TransferCategory.HISTORY in preview.categories && row.getLong("lastReadTime")>old.getLong("lastReadTime"))
                                        sql.execSQL("UPDATE books SET currentChapterIndex=?,scrollOffset=?,lastReadTime=?,isFinished=? WHERE id=? AND lastReadTime<?",arrayOf(row.getInt("currentChapterIndex"),row.getInt("scrollOffset"),row.getLong("lastReadTime"),row.getInt("isFinished"),id,row.getLong("lastReadTime")))
                                    merged++
                                } else {
                                    row.remove("id")
                                    row.put("customCoverUri", bookArtwork(row, null) ?: JSONObject.NULL)
                                    val id=ArchiveRows.insert(sql,table,row).toInt()
                                    bookIds[original]=id;added++
                                    // Later rows in this same package must see books inserted before chapters are copied.
                                    val inserted=JSONObject(row.toString()).put("id",id)
                                    existingBooks.add(inserted)
                                    insertedOrigins[id]=original
                                    existingFingerprints.getOrPut(identity){mutableListOf()}.add(inserted)
                                    originalFile?.let {existingFingerprints.getOrPut(it){mutableListOf()}.add(inserted)}
                                    localBodies[id]=incomingBody;localOriginals[id]=originalFile
                                }
                                if (shelfChosen && extracted.schema < ArchiveRows.MULTI_CATEGORY_SCHEMA && !envelope.optBoolean("parentOnly"))
                                    categories.legacyBook(bookIds.getValue(original), row.getString("category"))
                                payloads[original] = row.optString("filePath")
                                bookIdentities[original]=identity
                                putIdentity("books:${bookIds.getValue(original)}",identity)
                            }
                            "chapters" -> {
                                val oldId=row.getInt("id"); row.put("bookId",bookIds.getValue(row.getInt("bookId")))
                                val old=same(table,"bookId=? AND chapterOrder=?",arrayOf(row.getInt("bookId"),row.getInt("chapterOrder")))
                                if(old!=null) {
                                    chapterIds[oldId]=old.getInt("id")
                                    if(old.getString("content").isBlank() && row.getString("content").isNotBlank()) {
                                        sql.execSQL("UPDATE chapters SET content=?,startCharIndex=?,endCharIndex=? WHERE id=?",arrayOf(row.getString("content"),row.getLong("startCharIndex"),row.getLong("endCharIndex"),old.getInt("id")))
                                        merged++
                                    } else skipped++
                                }
                                else { row.remove("id"); chapterIds[oldId]=ArchiveRows.insert(sql,table,row).toInt(); added++ }
                            }
                            "favorites","comic_progress","comic_chapter_read" -> {
                                if (access?.hideOnline(row) == true || (table == "favorites" && !favoritesChosen)) {
                                    skipped++
                                    return@forEach
                                }
                                val columns=if(table=="comic_chapter_read") listOf("sourceId","comicId","chapterId") else listOf("sourceId","comicId")
                                val old=same(table,columns.joinToString(" AND ") { "$it=?" },columns.map { row.getString(it) }.toTypedArray())
                                if (table == "favorites") {
                                    acceptedFavorites.add(favoriteKey(row))
                                    if (old != null && extracted.schema < ArchiveRows.MULTI_CATEGORY_SCHEMA) categories.legacyFavorite(row)
                                    val local = validCustomCover(context.filesDir, old?.stringOrNull("customCoverPath"))
                                    val cover = local ?: artwork.install(row.stringOrNull("customCoverPath"))
                                    if (old != null && local == null && cover != null) {
                                        sql.execSQL("UPDATE favorites SET customCoverPath=? WHERE sourceId=? AND comicId=?",
                                            arrayOf(cover, row.getString("sourceId"), row.getString("comicId")))
                                        merged++
                                        return@forEach
                                    }
                                    row.put("customCoverPath", cover ?: JSONObject.NULL)
                                }
                                val newer=old!=null && when(table) { "comic_progress" -> row.getLong("lastReadAt")>old.getLong("lastReadAt"); "comic_chapter_read" -> row.getLong("updatedAt")>old.getLong("updatedAt"); else -> false }
                                // MERGE keeps independent novel page bookmarks. Use the newer
                                // chapter's progress; do not turn a comic flag into a novel offset.
                                if (table == "comic_chapter_read" && old != null &&
                                    old.optInt("bookmarked") == 1 && row.optInt("bookmarked") == 1 &&
                                    (!old.isNull("novelPageOffsets") || !row.isNull("novelPageOffsets"))) {
                                    val primary = if (newer) row else old
                                    val secondary = if (newer) old else row
                                    val offsets = (novelBookmarkOffsets(primary.stringOrNull("novelPageOffsets")) +
                                        novelBookmarkOffsets(secondary.stringOrNull("novelPageOffsets"))).distinct().joinToString(",")
                                    if (newer || offsets != old.stringOrNull("novelPageOffsets")) {
                                        ArchiveRows.insert(sql, table, primary.put("novelPageOffsets", offsets), true)
                                        merged++
                                    } else skipped++
                                } else if(old==null || newer) { ArchiveRows.insert(sql,table,row,true); if(old==null) added++ else merged++ } else skipped++
                            }
                            "bookmarks","highlights" -> {
                                row.put("bookId",bookIds.getValue(row.getInt("bookId"))); row.remove("id")
                                val old=if(table=="bookmarks") {
                                    val book = row.getInt("bookId")
                                    val chapter = row.getInt("chapterIndex")
                                    if (row.isNull("rawOffset")) same(table,
                                        "bookId=? AND chapterIndex=? AND rawOffset IS NULL AND scrollOffset=?",
                                        arrayOf(book, chapter, row.getInt("scrollOffset")))
                                    else same(table, "bookId=? AND chapterIndex=? AND rawOffset=?",
                                        arrayOf(book, chapter, row.getInt("rawOffset")))
                                }
                                    else same(table,"bookId=? AND chapterIndex=? AND selectedText=? AND note=? AND colorHex=?",arrayOf(row.getInt("bookId"),row.getInt("chapterIndex"),row.getString("selectedText"),row.getString("note"),row.getString("colorHex")))
                                if(old==null) { ArchiveRows.insert(sql,table,row); added++ }
                                else if(table=="bookmarks" && row.getLong("createdTime")>old.getLong("createdTime")) { row.put("id",old.getInt("id")); ArchiveRows.insert(sql,table,row,true); merged++ } else skipped++
                            }
                            "god_moments" -> {
                                val key = row.getString("bookId")
                                if (access != null && (key in access.hiddenWorks || ("::" in key && access.favoritesLocked))) {
                                    skipped++
                                    return@forEach
                                }
                                key.removePrefix("local_").toIntOrNull()?.let { old ->
                                    val mapped=bookIds[old]
                                    if(mapped==null){skipped++;return@forEach}
                                    if (key.startsWith("local_")) {
                                        // ComicReaderScreen uses the book itself as one chapter.
                                        row.put("bookId", "local_$mapped")
                                        if (row.getString("chapterId") == old.toString()) row.put("chapterId", mapped.toString())
                                    } else {
                                        row.put("bookId", mapped.toString())
                                        row.getString("chapterId").toIntOrNull()?.let {
                                            chapterIds[it]?.let { id -> row.put("chapterId", id.toString()) }
                                        }
                                    }
                                }
                                val old=same(table,"bookId=? AND chapterId=?",arrayOf(row.getString("bookId"),row.getString("chapterId")))
                                if(old==null || row.getLong("updatedAt")>old.getLong("updatedAt")) {
                                    row.remove("id"); old?.let { row.put("id",it.getLong("id")) }; ArchiveRows.insert(sql,table,row,true)
                                    if(old==null) added++ else merged++
                                } else skipped++
                            }
                            "reading_sessions" -> {
                                if (access?.hideUnlinkedRecord(row) == true) { skipped++; return@forEach }
                                if(!row.isNull("bookId")) row.put("bookId",bookIds.getValue(row.getInt("bookId")))
                                val old=same(table,"bookId IS ? AND bookTitle=? AND startTimeMs=?",arrayOf(if(row.isNull("bookId"))null else row.getInt("bookId"),row.getString("bookTitle"),row.getLong("startTimeMs")))
                                if(old==null) { row.remove("id"); ArchiveRows.insert(sql,table,row); added++ }
                                else if(row.getLong("endTimeMs")>old.getLong("endTimeMs")) { row.put("id",old.getLong("id")); ArchiveRows.insert(sql,table,row,true);merged++ } else skipped++
                            }
                        }
                    }
                    // Parent IDs are now final. Never resolve an incoming link against a
                    // coincidentally equal receiver ID or a favourite missing from the package.
                    if (preview.counts.keys.any { it in ArchiveRows.relationTables }) ArchiveRows.forEach(metadata) { table, row, _ ->
                        if (table !in ArchiveRows.relationTables) return@forEach
                        completed++
                        when (table) {
                            "book_categories" -> {
                                val local = bookIds[row.getInt("bookId")]
                                if (!shelfChosen || local == null) { skipped++; return@forEach }
                                categories.book(local, row)
                            }
                            "favorite_memberships" -> {
                                if (favoriteKey(row) !in acceptedFavorites) { skipped++; return@forEach }
                                categories.favorite(row)
                            }
                            "category_work_order" -> return@forEach // replay after memberships/legacy repair
                            "category_preferences" -> {
                                val allowed = when (row.getString("board")) {
                                    "SHELF" -> shelfChosen
                                    "FAVORITES" -> favoritesChosen && access?.favoritesLocked != true
                                    else -> false
                                }
                                if (!allowed) { skipped++; return@forEach }
                                categories.preferences(row)
                            }
                        }
                        merged++
                    }
                    if (shelfChosen || favoritesChosen) repairArchiveCategories(sql)
                    if ("category_work_order" in preview.counts) {
                        val scopes = ArchiveWorkOrders.exportScopes(sql, ArchiveAccess(sql, mode == ImportMode.REPLACE,
                            access?.favoritesLocked == true))
                        ArchiveRows.forEach(metadata, "category_work_order") { _, row, _ ->
                            val board = row.getString("board")
                            if ((board == "SHELF" && shelfChosen) ||
                                (board == "FAVORITES" && favoritesChosen && access?.favoritesLocked != true)) {
                                localRanks.offer(row, categories, bookIds, scopes)
                            }
                        }
                        localRanks.apply()
                    }
                    val incomingDaily=linkedMapOf<List<String>,Long>();val incomingSessions=linkedMapOf<List<String>,Long>()
                    for(table in listOf("reading_records","reading_sessions").filter { it in preview.counts }) ArchiveRows.forEach(metadata,table) { _,row,_ ->
                        if (access?.hideUnlinkedRecord(row) == true) return@forEach
                        if(!row.isNull("bookId") && row.getInt("bookId") !in bookIds)return@forEach
                        if(!row.isNull("bookId"))row.put("bookId",bookIds.getValue(row.getInt("bookId")))
                        val key=dayKey(row);val sums=if(table=="reading_records")incomingDaily else incomingSessions
                        sums[key]=(sums[key]?:0)+row.getLong("durationSeconds")
                    }
                    val unionSessions=ArchiveRows.all(sql,"reading_sessions").groupBy(::dayKey).mapValues { it.value.sumOf { row -> row.getLong("durationSeconds") } }
                    // Count the union of known sessions once; only unknown historical remainders use max.
                    for(key in incomingDaily.keys+incomingSessions.keys) {
                        val legacy=maxOf(((localDaily[key]?:0)-(localSessions[key]?:0)).coerceAtLeast(0),((incomingDaily[key]?:0)-(incomingSessions[key]?:0)).coerceAtLeast(0))
                        val seconds=(unionSessions[key]?:0)+legacy
                        val id=key[0].toIntOrNull()
                        sql.execSQL("DELETE FROM reading_records WHERE bookId IS ? AND bookTitle=? AND dateStr=?",arrayOf(id,key[1],key[2]))
                        ArchiveRows.insert(sql,"reading_records",JSONObject().put("bookId",id?:JSONObject.NULL).put("bookTitle",key[1]).put("dateStr",key[2]).put("durationSeconds",seconds));merged++
                    }
                    if(TransferCategory.HISTORY in preview.categories) {
                        val seconds=ArchiveRows.all(sql,"reading_records").sumOf { it.getLong("durationSeconds") }
                        check(context.getSharedPreferences("novel_reader_prefs",0).edit().putLong("total_read_time_seconds",seconds).commit())
                    }
                    // Relocate only resource fields, after JSON decoding. A literal Windows
                    // separator in encoded JSON is an escape sequence (e.g. "\f" in "\files").
                    val settings = extracted.settings
                    settings.optJSONObject("novel_reader_prefs")?.let { values ->
                        for (key in listOf("custom_splash_poster_uri", "custom_app_background_uri", "custom_font_path")) {
                            val item = values.optJSONObject(key) ?: continue
                            val localPath = item.optString("value").replace("@FILES@", files)
                            if (portablePath(localPath)) item.put("value", localPath) else values.remove(key)
                        }
                    }
                    PortableSettings.apply(context,settings,mode,bookIds)
                    if(preview.protectedFavorites) check(context.getSharedPreferences("novel_reader_prefs",0).edit().putBoolean("favorites_protected",true).commit())
                    ArchiveRows.insert(sql,"transfer_receipts",JSONObject().put("packageId",preview.packageId).put("importedAt",System.currentTimeMillis()),true)
                    ImportJournal.recordCommit(sql, stage.name)
                }
                finished = true
                // Failure rotating the undo files must never delete committed payloads.
                runCatching { ImportJournal.finish(context, sql) }.onFailure {
                    android.util.Log.e("ArchiveImporter", "Undo snapshot rotation deferred", it)
                    warnings.add(tr("已导入，回退快照整理失败"))
                }
                db.invalidationTracker.refreshVersionsAsync()
            }
            return ImportResult(added,merged,skipped,warnings.distinct())
        } catch(e: Exception) {
            if(prepared && !finished) withContext(NonCancellable) { ImportJournal.recover(context,sql); db.invalidationTracker.refreshVersionsAsync() }
            throw e
        } finally { artwork.finish(finished); chapterIndex?.close();if(!finished) stage.deleteRecursively() else {
            File(stage,"metadata.rows").delete()
            File(stage,"database.rows").delete(); File(stage,"settings.json").delete(); File(stage,"manifest.json").delete()
        } }
    }
    private fun tableLabel(table: String)=when(table) { "books","chapters" -> tr("书籍"); "reading_sessions","reading_records" -> tr("阅读记录"); "favorites" -> tr("收藏"); else -> tr("用户数据") }
}
