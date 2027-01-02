package com.example.data

import android.content.Context
import android.content.ContextWrapper
import android.net.Uri
import java.io.Closeable
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.util.UUID
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

private const val PUBLISH_BATCH_SIZE = 100

/** Parsers also support direct writes for in-place repairs and downloads. */
interface BookWriter {
    suspend fun insertBook(book: Book): Long
    suspend fun updateBook(book: Book)
    suspend fun insertChapters(chapters: List<Chapter>)
    suspend fun insertBookWithChapters(book: Book, chapters: List<Chapter>): Book
    suspend fun deleteBook(book: Book)
    suspend fun deleteChaptersForBook(bookId: Int)
}

/** Isolate parser output from Room and the live filesystem until placement is authorized.
 * Small books stay in memory. Spill large chapter streams to a private, disposable file. */
internal class ImportDraft(private val app: Context) : BookWriter, Closeable {
    private val root = File(app.cacheDir, "draft-${UUID.randomUUID()}").apply { check(mkdirs()) }.canonicalFile
    val context = object : ContextWrapper(app) {
        override fun getFilesDir() = root
    }
    private val spool = File(root, "chapters")
    private val memory = ArrayList<Chapter>()
    private var output: DataOutputStream? = null
    private var chars = 0
    private var count = 0
    private val installed = mutableListOf<File>()
    var committed = false

    override suspend fun insertBook(book: Book) = 0L
    override suspend fun updateBook(book: Book) = Unit
    override suspend fun deleteBook(book: Book) = Unit
    override suspend fun deleteChaptersForBook(bookId: Int) = Unit
    override suspend fun insertBookWithChapters(book: Book, chapters: List<Chapter>): Book {
        insertChapters(chapters)
        return book
    }

    private fun DataOutputStream.string(value: String?) {
        val bytes = value?.toByteArray()
        writeInt(bytes?.size ?: -1)
        if (bytes != null) write(bytes)
    }

    private fun DataInputStream.string(): String? {
        val length = readInt()
        return if (length < 0) null else ByteArray(length).also { readFully(it) }.decodeToString()
    }

    override suspend fun insertChapters(chapters: List<Chapter>) {
        for (chapter in chapters) {
            count++
            chars += chapter.content.length + chapter.title.length + (chapter.formatting?.length ?: 0)
            memory.add(chapter)
            if (chars >= 512 * 1024 || memory.size >= 2048) {
                val out = output ?: DataOutputStream(spool.outputStream().buffered()).also { output = it }
                for (row in memory) with(out) {
                    writeInt(row.chapterOrder)
                    string(row.title)
                    string(row.content)
                    writeLong(row.startCharIndex)
                    writeLong(row.endCharIndex)
                    string(row.formatting)
                    string(row.writingMode)
                }
                memory.clear()
                chars = 0
            }
        }
    }

    private fun install(from: File, to: File) {
        check(to.parentFile!!.isDirectory || to.parentFile!!.mkdirs())
        check(!to.exists() && from.renameTo(to)) { "无法保存导入文件" }
        installed.add(to)
    }

    suspend fun publish(dao: BookDao, draft: Book, source: Uri, destination: File): Book {
        output?.close()
        output = null
        check(count > 0 && count == draft.totalChapters)
        val rootDir = app.filesDir.canonicalFile
        // An undo snapshot can still own the previous digest path.
        val target = if (!destination.exists()) destination else
            File(destination.parentFile, "${destination.nameWithoutExtension}_${UUID.randomUUID()}.${destination.extension}")
        install(if (draft.isComic) File(draft.filePath) else File(requireNotNull(source.path)), target)
        val path = if (draft.isComic) target.absolutePath else Uri.fromFile(target).toString()
        val cover = draft.coverUri?.let { raw ->
            val file = File(raw)
            check(file.canonicalPath.startsWith(root.path + File.separator))
            val dest = File(rootDir, "${file.parentFile!!.name}/cover_${UUID.randomUUID()}.${file.extension}")
            install(file, dest)
            dest.absolutePath
        }
        val book = draft.copy(filePath = path, coverUri = cover)
        val id = dao.insertBook(book).toInt()
        val moves = mutableMapOf<String, String>()
        if (draft.isComic) moves[draft.filePath] = path
        else {
            moves["epzip:$source!"] = "epzip:$path!"
            for (family in listOf("epub_images", "docx_images", "mobi_images", "fb2_images")) {
                val dir = File(root, "$family/0")
                if (!dir.isDirectory) continue
                val dest = File(rootDir, "$family/$id")
                install(dir, dest)
                moves[dir.path + File.separator] = dest.path + File.separator
            }
        }
        suspend fun flush(rows: List<Chapter>) {
            currentCoroutineContext().ensureActive()
            dao.insertChapters(rows.map { row ->
                var content = row.content
                for ((before, after) in moves) content = content.replace(before, after)
                row.copy(bookId = id, content = content)
            })
        }
        forEachBatch(::flush)
        return book.copy(id = id)
    }

    internal suspend fun forEachBatch(flush: suspend (List<Chapter>) -> Unit) {
        output?.close()
        output = null
        if (count > memory.size) DataInputStream(spool.inputStream().buffered()).use { input ->
            val batch = ArrayList<Chapter>(PUBLISH_BATCH_SIZE)
            repeat(count - memory.size) {
                batch.add(Chapter(bookId = 0, chapterOrder = input.readInt(), title = input.string()!!,
                    content = input.string()!!, startCharIndex = input.readLong(), endCharIndex = input.readLong(),
                    formatting = input.string(), writingMode = input.string()))
                if (batch.size == PUBLISH_BATCH_SIZE) { flush(batch); batch.clear() }
            }
            if (batch.isNotEmpty()) flush(batch)
        }
        for (batch in memory.chunked(PUBLISH_BATCH_SIZE)) flush(batch)
    }

    override fun close() {
        runCatching { output?.close() }
        if (!committed) installed.forEach { it.deleteRecursively() }
        root.deleteRecursively()
    }
}
