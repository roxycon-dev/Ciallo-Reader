package com.example.data

import android.net.Uri
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File
import java.security.MessageDigest

/** Android file URIs contain escaped path separators on Windows JVMs. Decode only
 * file: values. A bare path may itself contain a literal percent or hash character. */
internal fun localBookPath(raw: String): String? = when {
    File(raw).isAbsolute -> raw
    raw.startsWith("file://") -> Uri.decode(raw.removePrefix("file://")).takeIf { File(it).isAbsolute }
    else -> null
}

data class ImportCandidate(val id: Int, val filePath: String, val contentType: String)

/** Shared by one selection. Only look up rows added since the previous file.
 * Never use the index as authorization: fetch the current row again under the gate. */
internal class ImportIndex(private val dao: BookDao, private val root: File) {
    private val mutex = Mutex()
    @Volatile var firstAdded: Book? = null
        private set

    suspend fun recordAdded(book: Book) = mutex.withLock {
        if (firstAdded == null) firstAdded = book
    }
    private var lastId = 0
    private val generation = ContentMutationGate.epoch
    private val known = mutableMapOf<Pair<Boolean, String>, MutableList<ImportCandidate>>()
    private val legacy = mutableMapOf<Pair<Boolean, Long>, MutableList<Pair<File, ImportCandidate>>>()

    suspend fun find(comic: Boolean, digest: String, size: Long): Book? = mutex.withLock {
        if (generation != ContentMutationGate.epoch) throw CategoryDenied()
        for (row in dao.importCandidates(lastId)) {
            val path = localBookPath(row.filePath)
            val managedDigest = LibraryStorage.importDigest(row.filePath)
            if (managedDigest != null) {
                known.getOrPut((row.contentType == "COMIC") to managedDigest) { mutableListOf() }.add(row)
            } else if (!path.isNullOrEmpty()) {
                val stored = File(path)
                val isComic = row.contentType == "COMIC"
                val hash = when {
                    stored.parentFile == root && isComic -> stored.name.removePrefix("comics_import_")
                    stored.parentFile == File(root, "imports") && !isComic -> stored.nameWithoutExtension
                    else -> ""
                }
                if (hash.matches(DIGEST)) {
                    known.getOrPut(isComic to hash) { mutableListOf() }.add(row)
                } else {
                    val source = if (isComic) File(stored, "original").listFiles()?.singleOrNull { it.isFile } else stored
                    if (source != null && source.isFile)
                        legacy.getOrPut(isComic to source.length()) { mutableListOf() }.add(source to row)
                }
            }
            lastId = row.id
        }
        val key = comic to digest
        if (key !in known) {
            // Equal-sized legacy originals are read at most once per batch, even on misses.
            for ((file, row) in legacy.remove(comic to size).orEmpty()) {
                val hash = try { hash(file) } catch (_: java.io.IOException) { continue }
                known.getOrPut(comic to hash) { mutableListOf() }.add(row)
            }
        }
        for (candidate in known[key].orEmpty()) {
            val live = dao.getBookById(candidate.id)
            if (live != null && live.isComic == comic &&
                (live.filePath == candidate.filePath || LibraryStorage.importDigest(live.filePath) == digest)) return@withLock live
        }
        null
    }

    private suspend fun hash(file: File): String {
        val job = currentCoroutineContext()
        val sha = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val block = ByteArray(64 * 1024)
            while (true) {
                job.ensureActive()
                val count = input.read(block)
                if (count < 0) break
                sha.update(block, 0, count)
            }
        }
        return sha.digest().joinToString("") { "%02x".format(it) }
    }

    companion object { val DIGEST = Regex("[a-f0-9]{64}") }
}
