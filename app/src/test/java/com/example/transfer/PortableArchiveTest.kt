package com.example.transfer

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.data.AppDatabase
import com.example.data.Book
import com.example.data.Bookmark
import com.example.data.BackupArchive
import com.example.data.favorite.ChapterReadEntity
import com.example.data.favorite.novelBookmarks
import kotlinx.coroutines.flow.first
import com.example.data.Chapter
import com.example.data.PrivacyManager
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Before
import org.junit.After
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.util.UUID
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[33])
class PortableArchiveTest {
    private lateinit var context:Context
    private lateinit var db:AppDatabase
    private lateinit var root:File
    private fun file()=File(context.cacheDir,"test-${UUID.randomUUID()}.ciallo")
    @Before fun setup()=runBlocking {
        val base=ApplicationProvider.getApplicationContext<Context>()
        root=java.nio.file.Files.createTempDirectory("pt-").toFile()
        // SQLite4Java on Windows cannot open the very long Robolectric method-specific paths.
        context=object:android.content.ContextWrapper(base) {
            override fun getFilesDir()=File(root,"f").apply {mkdirs()}
            override fun getCacheDir()=File(root,"c").apply {mkdirs()}
        }
        db=androidx.room.Room.inMemoryDatabaseBuilder(context,AppDatabase::class.java).allowMainThreadQueries().build()
        AppDatabase::class.java.getDeclaredField("INSTANCE").apply { isAccessible=true;set(null,db) }
        val sql=db.openHelper.writableDatabase
        ArchiveRows.journalTables.asReversed().forEach { sql.execSQL("DELETE FROM `$it`") }
        PortableSettings.stores.forEach { context.getSharedPreferences(it,0).edit().clear().commit() }
        context.getSharedPreferences("privacy_prefs",0).edit().clear().commit()
        listOf("transfer_journal","transfer_undo","source_configs").forEach { File(context.filesDir,it).deleteRecursively() }
    }
    @After fun cleanup(){if(::db.isInitialized)db.close();if(::root.isInitialized)root.deleteRecursively()}
    private suspend fun book(title:String="同名书",body:String="测试正文",category:String="默认"):Int {
        return db.bookDao().insertBookWithChapters(Book(title=title,filePath="",category=category,totalChapters=1),
            listOf(Chapter(bookId=0,chapterOrder=0,title="第一章",content=body))).id
    }
    @Test fun customCoversRejectUnownedOrUnselectedPaths() = runBlocking {
        val id = book()
        val dir = File(context.filesDir, "custom_covers").apply { mkdirs() }
        val cover = File(dir, "book_${id}_0123abcd.jpg").apply { writeText("jpg") }
        db.bookDao().setCustomCovers(listOf(id), cover.path)
        val archive = file()
        PortableArchive.export(context, archive, ExportSelection(setOf(TransferCategory.HISTORY))) {}
        java.util.zip.ZipFile(archive).use { zip ->
            assertNull(zip.getEntry("files/custom_covers/${cover.name}"))
            val rows = zip.getInputStream(zip.getEntry("database.rows")).bufferedReader().use { it.readText() }
            assertFalse(rows.contains(cover.name))
        }
        val resources = mutableMapOf<String, File>()
        assertNull(com.example.data.archiveArtwork(context.filesDir, "content://gallery/item", resources))
        assertNull(com.example.data.archiveArtwork(context.filesDir, File(context.filesDir, cover.name).path, resources))
        assertTrue(resources.isEmpty())
        for (path in listOf(cover.path, "@FILES@/custom_covers/../${cover.name}",
            "@FILES@/custom_covers/.tmp_job", "@FILES@/imports/${cover.name}", "https://invalid/${cover.name}")) {
            assertTrue(runCatching { com.example.data.IncomingArtwork.checkedName(path) }.isFailure)
        }
    }

    @Test fun embeddedArtworkKeepsDimensionsAndRebindsToTheReceivedBookOnly() = runBlocking {
        val id = book()
        val novel = File(context.filesDir, "book.epub").apply { writeText("archive") }
        val picture = File(context.filesDir, "epub_images/$id/photo.jpg").apply {
            parentFile!!.mkdirs(); writeText("embedded")
        }
        val foreign = File(context.filesDir, "epub_images/${id + 1}/other.jpg").apply {
            parentFile!!.mkdirs(); writeText("private")
        }
        val body = "[IMG:${picture.path}|640|900][IMG:${foreign.path}|100|100][IMG:epzip:${novel.path}!chapter.jpg|720|800]"
        val sql = db.openHelper.writableDatabase
        sql.execSQL("UPDATE books SET filePath=? WHERE id=?", arrayOf(novel.path, id))
        sql.execSQL("UPDATE chapters SET content=? WHERE bookId=?", arrayOf(body, id))
        val archive = file()
        val selection = ExportSelection(setOf(TransferCategory.BOOKS))
        PortableArchive.export(context, archive, selection) {}
        java.util.zip.ZipFile(archive).use { zip ->
            assertNotNull(zip.getEntry("files/epub_images/$id/photo.jpg"))
            assertNull(zip.getEntry("files/epub_images/${id + 1}/other.jpg"))
        }
        sql.execSQL("DELETE FROM chapters")
        sql.execSQL("DELETE FROM books")
        ArchiveImporter.import(context, archive, ImportMode.MERGE) {}
        val target = db.bookDao().getAllBooksSync().single()
        assertNotEquals(id, target.id)
        val content = db.bookDao().getChaptersListForBook(target.id).single().content
        val moved = File(content.substringAfter("[IMG:").substringBefore('|'))
        assertEquals("embedded", moved.readText())
        assertEquals(target.id.toString(), moved.parentFile!!.name)
        assertTrue(content.contains("|640|900]"))
        assertTrue(content.contains("[IMG:epzip:${target.filePath}!chapter.jpg|720|800]"))
        assertFalse(content.contains("other.jpg"))
        val again = file()
        PortableArchive.export(context, again, selection) {}
        java.util.zip.ZipFile(again).use { zip ->
            assertNotNull(zip.getEntry("files/epub_images/${target.id}/photo.jpg"))
        }
    }

    @Test fun pageAnchorsSurviveBackupAndMergeAcrossTwoCopiesOfTheSameChapter() = runBlocking {
        val id = book(body = "河岸读书".repeat(200))
        val local = db.bookDao()
        val online = db.favoriteDao()
        val a = Bookmark(bookId = id, chapterIndex = 0, scrollOffset = 75, title = "旧", snippet = "旧记录")
        listOf(a, a.copy(rawOffset = 0), a.copy(rawOffset = 220)).forEach { local.insertBookmark(it) }
        val saved = ChapterReadEntity("source", "work", "c", bookmarked = true,
            novelPageOffsets = "220,0", updatedAt = 100L)
        online.upsertChapterStates(listOf(saved))
        val backup = BackupArchive.export(context, file())
        val archive = file()
        PortableArchive.export(context, archive, ExportSelection()) {}
        local.deleteBookmarksForBook(id)
        local.insertBookmark(a.copy(rawOffset = 330))
        online.upsertChapterStates(listOf(saved.copy(pageIndex = 6, novelPageOffsets = "330,0", updatedAt = 200L)))
        ArchiveImporter.import(context, archive, ImportMode.MERGE) {}
        assertEquals(setOf(null, 0, 220, 330), local.getBookmarksForBook(id).first().map { it.rawOffset }.toSet())
        val merged = requireNotNull(online.chapterState("source", "work", "c"))
        assertEquals(6, merged.pageIndex)
        assertEquals(listOf(330, 0, 220), merged.novelBookmarks())

        assertTrue(BackupArchive.restore(context, backup))
        assertEquals(setOf(null, 0, 220), local.getBookmarksForBook(id).first().map { it.rawOffset }.toSet())
        assertEquals(saved, online.chapterState("source", "work", "c"))
    }

    @Test fun legacyBackupWithoutEitherAnchorColumnRestoresAndCanMerge() = runBlocking {
        val id = book()
        db.bookDao().insertBookmark(Bookmark(bookId = id, chapterIndex = 0, scrollOffset = 32,
            title = "第一章", snippet = "旧记录"))
        db.favoriteDao().upsertChapterStates(listOf(ChapterReadEntity("s", "w", "c", bookmarked = true)))
        val archive = file()
        rewrite(BackupArchive.export(context, file()), archive) { name, bytes ->
            if (name != "database.rows") bytes else bytes.toString(Charsets.UTF_8).lines()
                .filter { it.isNotBlank() }.joinToString("\n", postfix = "\n") { line ->
                    val envelope = JSONObject(line)
                    envelope.optJSONObject("row")?.let { it.remove("rawOffset"); it.remove("novelPageOffsets") }
                    envelope.toString()
                }.toByteArray()
        }
        assertTrue(BackupArchive.restore(context, archive))
        assertEquals(listOf(0), db.favoriteDao().chapterState("s", "w", "c")!!.novelBookmarks())
        val old = db.bookDao().getBookmarksForBook(id).first().single()
        assertNull(old.rawOffset)
        assertEquals(32, old.scrollOffset)
        db.bookDao().insertBookmark(old.copy(id = 0, rawOffset = 0))
        ArchiveImporter.import(context, archive, ImportMode.MERGE) {}
        val merged = db.bookDao().getBookmarksForBook(id).first()
        assertEquals(2, merged.size)
        assertEquals(setOf(null, 0), merged.map { it.rawOffset }.toSet())
    }

    @Test fun versionTwoRoundTripAndRepeatedMergeAreIdempotent()=runBlocking {
        book(); val archive=file(); PortableArchive.export(context,archive,ExportSelection()){}
        val preview=PortableArchive.inspect(context,archive)
        assertEquals(2,preview.version); assertEquals(1,preview.counts["books"])
        ArchiveRows.tables.asReversed().forEach { db.openHelper.writableDatabase.execSQL("DELETE FROM `$it`") }
        val result=ArchiveImporter.import(context,archive,ImportMode.MERGE){}
        assertTrue(result.added>0); assertEquals(1,db.bookDao().getBooksCount())
        val repeated=ArchiveImporter.import(context,archive,ImportMode.MERGE){}
        assertEquals(0,repeated.added); assertEquals(1,db.bookDao().getBooksCount())
        assertEquals("测试正文",db.bookDao().getChaptersListForBook(db.bookDao().getAllBooksSync().single().id).single().content)
    }
    @Test fun distinctPackagesOfSameDataDoNotDuplicateBooksOrAnnotations()=runBlocking {
        val id=book()
        val row=JSONObject().put("bookId",id).put("chapterIndex",0).put("selectedText","片段").put("note","笔记").put("colorHex","#abcdef").put("createdTime",123L)
        ArchiveRows.insert(db.openHelper.writableDatabase,"highlights",row)
        val first=file(); val second=file()
        PortableArchive.export(context,first,ExportSelection()){};PortableArchive.export(context,second,ExportSelection()){}
        ArchiveImporter.import(context,first,ImportMode.MERGE){};ArchiveImporter.import(context,second,ImportMode.MERGE){}
        assertEquals(1,db.bookDao().getBooksCount()); assertEquals(1,ArchiveRows.all(db.openHelper.writableDatabase,"highlights").size)
    }
    @Test fun sameTitleWithDifferentBodyStaysSeparate()=runBlocking {
        book(body="第一份正文");val archive=file();PortableArchive.export(context,archive,ExportSelection()){}
        db.openHelper.writableDatabase.execSQL("DELETE FROM chapters");db.openHelper.writableDatabase.execSQL("DELETE FROM books")
        book(body="另一版正文")
        ArchiveImporter.import(context,archive,ImportMode.MERGE){}
        assertEquals(2,db.bookDao().getBooksCount())
    }
    @Test fun missingOriginalOnReceiverStillMergesByBodyAndKeepsLocalBook()=runBlocking {
        val id=book()
        val original=File(context.filesDir,"original.txt").apply {writeText("测试正文")}
        val sql=db.openHelper.writableDatabase
        sql.execSQL("UPDATE books SET filePath=?,lastReadTime=200,scrollOffset=17 WHERE id=?",arrayOf(original.path,id))
        ArchiveRows.insert(sql,"highlights",JSONObject().put("bookId",id).put("chapterIndex",0).put("selectedText","片段").put("note","发送方笔记").put("colorHex","#abcdef").put("createdTime",123L))
        val archive=file();PortableArchive.export(context,archive,ExportSelection()){}
        original.delete()
        sql.execSQL("UPDATE books SET category='本机分类',lastReadTime=100,scrollOffset=3 WHERE id=?",arrayOf(id))
        sql.execSQL("DELETE FROM highlights")
        ArchiveImporter.import(context,archive,ImportMode.MERGE){}
        val merged=db.bookDao().getAllBooksSync().single()
        assertEquals(id,merged.id);assertEquals("本机分类",merged.category);assertEquals(17,merged.scrollOffset)
        assertEquals(id,ArchiveRows.all(sql,"highlights").single().getInt("bookId"))
        val again=file();PortableArchive.export(context,again,ExportSelection()){}
        ArchiveImporter.import(context,again,ImportMode.MERGE){}
        assertEquals(1,db.bookDao().getBooksCount())
    }
    @Test fun missingOriginalOnSenderStillMatchesReceiversOriginal()=runBlocking {
        val id=book();val archive=file();PortableArchive.export(context,archive,ExportSelection()){}
        val original=File(context.filesDir,"receiver.txt").apply {writeText("测试正文")}
        db.openHelper.writableDatabase.execSQL("UPDATE books SET filePath=? WHERE id=?",arrayOf(original.path,id))
        ArchiveImporter.import(context,archive,ImportMode.MERGE){}
        assertEquals(id,db.bookDao().getAllBooksSync().single().id)
    }
    @Test fun onlineBookWithUncachedIncomingChapterDoesNotDuplicateCachedReceiver()=runBlocking {
        val id=book(body="");val sql=db.openHelper.writableDatabase
        sql.execSQL("UPDATE books SET sourceId='source',comicId='resource' WHERE id=?",arrayOf(id))
        val archive=file();PortableArchive.export(context,archive,ExportSelection()){}
        sql.execSQL("UPDATE chapters SET content='已缓存的正文' WHERE bookId=?",arrayOf(id))
        ArchiveImporter.import(context,archive,ImportMode.MERGE){}
        assertEquals(id,db.bookDao().getAllBooksSync().single().id)
        assertEquals("已缓存的正文",db.bookDao().getChaptersListForBook(id).single().content)
    }
    @Test fun onlineBookWithChangedNonemptyBodyStaysSeparate()=runBlocking {
        val id=book(body="旧版正文");val sql=db.openHelper.writableDatabase
        sql.execSQL("UPDATE books SET sourceId='source',comicId='resource' WHERE id=?",arrayOf(id))
        val archive=file();PortableArchive.export(context,archive,ExportSelection()){}
        sql.execSQL("UPDATE chapters SET content='不同版本正文' WHERE bookId=?",arrayOf(id))
        ArchiveImporter.import(context,archive,ImportMode.MERGE){}
        assertEquals(2,db.bookDao().getBooksCount())
    }
    @Test fun samePackageWithFileAndBodyCopiesOnlyAddsOneBook()=runBlocking {
        val id=book();book()
        val original=File(context.filesDir,"original.txt").apply {writeText("测试正文")}
        val sql=db.openHelper.writableDatabase
        sql.execSQL("UPDATE books SET filePath=? WHERE id=?",arrayOf(original.path,id))
        val archive=file();PortableArchive.export(context,archive,ExportSelection()){}
        sql.execSQL("DELETE FROM chapters");sql.execSQL("DELETE FROM books")
        ArchiveImporter.import(context,archive,ImportMode.MERGE){}
        assertEquals(1,db.bookDao().getBooksCount())
    }
    @Test fun cachedIncomingChapterFillsReceiverWithoutCreatingSecondBook()=runBlocking {
        val id=book();val sql=db.openHelper.writableDatabase
        sql.execSQL("UPDATE books SET sourceId='source',comicId='resource' WHERE id=?",arrayOf(id))
        val archive=file();PortableArchive.export(context,archive,ExportSelection()){}
        sql.execSQL("UPDATE chapters SET content='' WHERE bookId=?",arrayOf(id))
        ArchiveImporter.import(context,archive,ImportMode.MERGE){}
        assertEquals(id,db.bookDao().getAllBooksSync().single().id)
        assertEquals("测试正文",db.bookDao().getChaptersListForBook(id).single().content)
    }
    @Test fun sameBodyWithDifferentReadableOriginalsStaysSeparate()=runBlocking {
        val id=book();val original=File(context.filesDir,"original.txt").apply {writeText("一种编码的原文件")}
        val sql=db.openHelper.writableDatabase
        sql.execSQL("UPDATE books SET filePath=? WHERE id=?",arrayOf(original.path,id))
        val archive=file();PortableArchive.export(context,archive,ExportSelection()){}
        original.writeText("另一种原文件")
        ArchiveImporter.import(context,archive,ImportMode.MERGE){}
        assertEquals(2,db.bookDao().getBooksCount())
    }
    @Test fun portableImagePathsMatchByImageBytesButDifferentImagesStaySeparate()=runBlocking {
        val image=File(context.filesDir,"page.jpg").apply {writeBytes(byteArrayOf(1,2,3))}
        val id=book(body="正文[IMG:${image.path}]")
        val archive=file();PortableArchive.export(context,archive,ExportSelection()){}
        ArchiveImporter.import(context,archive,ImportMode.MERGE){}
        assertEquals(id,db.bookDao().getAllBooksSync().single().id)
        val other=File(context.filesDir,"other.jpg").apply {writeBytes(byteArrayOf(4,5,6))}
        db.openHelper.writableDatabase.execSQL("UPDATE chapters SET content=? WHERE bookId=?",arrayOf("正文[IMG:${other.path}]",id))
        // A fresh package from the first device must not merge different image content by title.
        val reexport=file();rewrite(archive,reexport){name,data ->if(name=="manifest.json")JSONObject(data.toString(Charsets.UTF_8)).put("packageId",UUID.randomUUID().toString()).toString().toByteArray()else data}
        ArchiveImporter.import(context,reexport,ImportMode.MERGE){}
        assertEquals(2,db.bookDao().getBooksCount())
    }
    @Test fun differentVersionsInsideOnePackageRemainSeparate()=runBlocking {
        val first=book(body="版本一");val second=book(body="版本二");val sql=db.openHelper.writableDatabase
        sql.execSQL("UPDATE books SET sourceId='source',comicId='resource' WHERE id IN (?,?)",arrayOf(first,second))
        val archive=file();PortableArchive.export(context,archive,ExportSelection()){}
        sql.execSQL("DELETE FROM chapters");sql.execSQL("DELETE FROM books")
        ArchiveImporter.import(context,archive,ImportMode.MERGE){}
        assertEquals(2,db.bookDao().getBooksCount())
    }
    @Test fun comicPagePathsOnDifferentDevicesMergeUsingPageBytes()=runBlocking {
        val sender=File(context.filesDir,"sender-pages").apply {mkdirs()}
        val page=File(sender,"1.jpg").apply {writeBytes(byteArrayOf(1,2,3))}
        val id=book(body=page.path);val sql=db.openHelper.writableDatabase
        sql.execSQL("UPDATE books SET contentType='COMIC',filePath=? WHERE id=?",arrayOf(sender.path,id))
        val archive=file();PortableArchive.export(context,archive,ExportSelection()){}
        val receiver=File(context.filesDir,"receiver-pages").apply {mkdirs()}
        val received=File(receiver,"1.jpg").apply {writeBytes(page.readBytes())}
        sql.execSQL("UPDATE books SET filePath=? WHERE id=?",arrayOf(receiver.path,id))
        sql.execSQL("UPDATE chapters SET content=? WHERE bookId=?",arrayOf(received.path,id))
        ArchiveImporter.import(context,archive,ImportMode.MERGE){}
        assertEquals(id,db.bookDao().getAllBooksSync().single().id)
        assertEquals(received.path,db.bookDao().getChaptersListForBook(id).single().content)
    }
    @Test fun duplicateRowsWithDifferentIdentityFormsKeepTheNewestProgress()=runBlocking {
        val first=book();val second=book();val third=book();val sql=db.openHelper.writableDatabase
        val original=File(context.filesDir,"original.txt").apply {writeText("测试正文")}
        sql.execSQL("UPDATE books SET lastReadTime=100,scrollOffset=10 WHERE id=?",arrayOf(first))
        sql.execSQL("UPDATE books SET filePath=?,lastReadTime=300,scrollOffset=30 WHERE id=?",arrayOf(original.path,second))
        sql.execSQL("UPDATE books SET lastReadTime=200,scrollOffset=20 WHERE id=?",arrayOf(third))
        val archive=file();PortableArchive.export(context,archive,ExportSelection()){}
        sql.execSQL("DELETE FROM chapters");sql.execSQL("DELETE FROM books")
        ArchiveImporter.import(context,archive,ImportMode.MERGE){}
        val merged=db.bookDao().getAllBooksSync().single()
        assertEquals(300L,merged.lastReadTime);assertEquals(30,merged.scrollOffset)
    }
    @Test fun protectedCategoriesAndTheirAnnotationsAreExcludedByDefault()=runBlocking {
        ArchiveRows.insert(db.openHelper.writableDatabase,"categories",JSONObject().put("name","私密").put("isProtected",1))
        val id=book(category="私密");book(title="公开书")
        ArchiveRows.insert(db.openHelper.writableDatabase,"highlights",JSONObject().put("bookId",id).put("chapterIndex",0).put("selectedText","秘密").put("note","").put("colorHex","#abcdef").put("createdTime",1))
        val archive=file();PortableArchive.export(context,archive,ExportSelection()){}
        val extracted=PortableArchive.extract(context,archive)
        try {assertEquals(1,extracted.preview.counts["books"]);assertNull(extracted.preview.counts["highlights"])
            assertFalse(File(extracted.directory,"database.rows").readText().contains("秘密"))
        }finally{extracted.directory.deleteRecursively()}
    }
    @Test fun settingsKeepReceiverValuesDuringMergeAndCredentialsNeverExport()=runBlocking {
        val prefs=context.getSharedPreferences("novel_reader_prefs",0)
        prefs.edit().putFloat("font_size",21f).putString("api_key","do-not-export").commit()
        val archive=file();PortableArchive.export(context,archive,ExportSelection(setOf(TransferCategory.SETTINGS))){}
        val extracted=PortableArchive.extract(context,archive)
        try {assertFalse(extracted.settings.toString().contains("do-not-export"))}finally{extracted.directory.deleteRecursively()}
        prefs.edit().putFloat("font_size",30f).commit()
        ArchiveImporter.import(context,archive,ImportMode.MERGE){}
        assertEquals(30f,prefs.getFloat("font_size",0f));assertEquals("do-not-export",prefs.getString("api_key",null))
    }
    @Test fun changedPayloadIsRejectedBeforeMutatingReceiver()=runBlocking {
        book();val archive=file();PortableArchive.export(context,archive,ExportSelection()){}
        val corrupt=file();rewrite(archive,corrupt) { name,data -> if(name=="database.rows")data+" ".toByteArray()else data }
        assertFails { PortableArchive.inspect(context,corrupt) }
        assertEquals(1,db.bookDao().getBooksCount());assertFalse(File(context.filesDir,"transfer_journal/pending.json").exists())
    }
    @Test fun zipTraversalAndUnknownVersionsAreRejected()=runBlocking {
        val archive=file();ZipOutputStream(archive.outputStream()).use { zip ->zip.putNextEntry(ZipEntry("files/../../outside"));zip.write(byteArrayOf(1));zip.closeEntry()}
        assertFails {PortableArchive.inspect(context,archive)}
        val valid=file();PortableArchive.export(context,valid,ExportSelection()){}
        val future=file();rewrite(valid,future) {name,data ->if(name=="manifest.json")JSONObject(data.toString(Charsets.UTF_8)).put("version",99).toString().toByteArray()else data}
        assertFails {PortableArchive.inspect(context,future)}
    }
    @Test fun partialCommitRecoveryRestoresRowsAndPreferences()=runBlocking {
        book();val sql=db.openHelper.writableDatabase
        val prefs=context.getSharedPreferences("novel_reader_prefs",0);prefs.edit().putFloat("font_size",22f).commit()
        ImportJournal.prepare(context,sql,"received_${UUID.randomUUID()}",false)
        sql.execSQL("DELETE FROM books");prefs.edit().putFloat("font_size",40f).commit()
        ImportJournal.recover(context,sql)
        assertEquals(1,db.bookDao().getBooksCount());assertEquals(22f,prefs.getFloat("font_size",0f))
        assertFalse(File(context.filesDir,"transfer_journal/pending.json").exists())
    }
    @Test fun replacementRetainsUndoAndUndoRestoresOldShelf()=runBlocking {
        book(title="发送方书籍");val archive=file();PortableArchive.export(context,archive,ExportSelection()){}
        db.openHelper.writableDatabase.execSQL("DELETE FROM chapters");db.openHelper.writableDatabase.execSQL("DELETE FROM books")
        book(title="接收方原有书籍",body="原有正文")
        ArchiveImporter.import(context,archive,ImportMode.REPLACE){}
        assertEquals("发送方书籍",db.bookDao().getAllBooksSync().single().title);assertTrue(ImportJournal.hasUndo(context))
        ImportJournal.activateUndo(context);ImportJournal.recover(context,db.openHelper.writableDatabase)
        assertEquals("接收方原有书籍",db.bookDao().getAllBooksSync().single().title)
    }
    @Test fun protectedImportRequiresReceiverPin()=runBlocking {
        ArchiveRows.insert(db.openHelper.writableDatabase,"categories",JSONObject().put("name","受保护").put("isProtected",1));book(category="受保护")
        val archive=file();PortableArchive.export(context,archive,ExportSelection(protectedAuthorized=true)){}
        assertFails {ArchiveImporter.import(context,archive,ImportMode.MERGE){}}
        PrivacyManager(context).enableWithPin("123456")
        ArchiveImporter.import(context,archive,ImportMode.MERGE){}
        Unit
    }
    @Test fun legacyZipIsRecognizedAndMerged()=runBlocking {
        book();val archive=file();com.example.data.BackupArchive.export(context,archive)
        assertEquals(1,PortableArchive.inspect(context,archive).version)
        ArchiveImporter.import(context,archive,ImportMode.MERGE){}
        assertEquals(1,db.bookDao().getBooksCount())
    }
    @Test fun readingTimeCountsUnionOfSessionsAndDoesNotGrowOnRoundTrip()=runBlocking {
        val id=book();val sql=db.openHelper.writableDatabase
        fun session(start:Long)=JSONObject().put("bookId",id).put("bookTitle","同名书").put("dateStr","2026-10-18")
            .put("startTimeMs",start).put("endTimeMs",start+60000).put("durationSeconds",60).put("startHour",10)
        ArchiveRows.insert(sql,"reading_sessions",session(1000))
        ArchiveRows.insert(sql,"reading_records",JSONObject().put("bookId",id).put("bookTitle","同名书").put("dateStr","2026-10-18").put("durationSeconds",60))
        val a=file();PortableArchive.export(context,a,ExportSelection()){}
        sql.execSQL("DELETE FROM reading_sessions");sql.execSQL("DELETE FROM reading_records")
        ArchiveRows.insert(sql,"reading_sessions",session(100000))
        ArchiveRows.insert(sql,"reading_records",JSONObject().put("bookId",id).put("bookTitle","同名书").put("dateStr","2026-10-18").put("durationSeconds",60))
        ArchiveImporter.import(context,a,ImportMode.MERGE){}
        assertEquals(120L,ArchiveRows.all(sql,"reading_records").sumOf {it.getLong("durationSeconds")})
        val b=file();PortableArchive.export(context,b,ExportSelection()){}
        ArchiveImporter.import(context,b,ImportMode.MERGE){}
        assertEquals(120L,ArchiveRows.all(sql,"reading_records").sumOf {it.getLong("durationSeconds")})
    }
    @Test fun selectingHistoryWithoutBooksDoesNotCreateUnreadableShelfItems()=runBlocking {
        book();val archive=file();PortableArchive.export(context,archive,ExportSelection(setOf(TransferCategory.HISTORY))){}
        db.openHelper.writableDatabase.execSQL("DELETE FROM chapters");db.openHelper.writableDatabase.execSQL("DELETE FROM books")
        val result=ArchiveImporter.import(context,archive,ImportMode.MERGE){}
        assertEquals(0,db.bookDao().getBooksCount());assertTrue(result.warnings.isNotEmpty())
    }
    @Test fun settingsOnlyContainsNoNovelBodyAndNoWrongLocalBookConfiguration()=runBlocking {
        val id=book(body="不应进入设置包的正文")
        context.getSharedPreferences("comic_reader_store",0).edit().putString("book_cfg_$id","{\"mode\":\"SINGLE\"}").commit()
        val archive=file();PortableArchive.export(context,archive,ExportSelection(setOf(TransferCategory.SETTINGS))){}
        val extracted=PortableArchive.extract(context,archive)
        try {assertFalse(File(extracted.directory,"database.rows").readText().contains("不应进入设置包的正文"))}finally{extracted.directory.deleteRecursively()}
        db.openHelper.writableDatabase.execSQL("DELETE FROM chapters");db.openHelper.writableDatabase.execSQL("DELETE FROM books")
        context.getSharedPreferences("comic_reader_store",0).edit().clear().commit()
        ArchiveImporter.import(context,archive,ImportMode.MERGE){}
        assertFalse(context.getSharedPreferences("comic_reader_store",0).contains("book_cfg_$id"))
    }
    private suspend fun assertFails(action:suspend()->Unit) {
        var failed=false;try{action()}catch(_:Exception){failed=true};assertTrue("Expected validation failure",failed)
    }
    private fun rewrite(source:File,target:File,transform:(String,ByteArray)->ByteArray) {
        ZipInputStream(source.inputStream()).use { input ->ZipOutputStream(target.outputStream()).use { output ->while(true){val entry=input.nextEntry?:break
            output.putNextEntry(ZipEntry(entry.name));output.write(transform(entry.name,input.readBytes()));output.closeEntry();input.closeEntry()
        } } }
    }
}
