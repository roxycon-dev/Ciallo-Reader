package com.example.source.sync

import android.util.AtomicFile
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import java.security.MessageDigest

/** Supply a file under app-private noBackupFilesDir; never call directly on main. */
class AndroidSourceCatalogStorage(file: File) : SourceCatalogStorage {
    private val file = AtomicFile(file)
    private val guard = Any()

    override fun read(): ByteArray? = synchronized(guard) { readVerifiedLength() }

    private fun readVerifiedLength(): ByteArray? = try {
        file.openRead().use { it.readCatalogBounded(SourceCatalogLimits.STATE) }
    } catch (e: FileNotFoundException) {
        if (file.baseFile.exists() || File(file.baseFile.path + ".bak").exists()) throw e
        null
    } catch (error: SourceCatalogRejected) {
        if (error.reason == SourceCatalogRejectReason.TOO_LARGE) {
            throw SourceCatalogRejected(SourceCatalogRejectReason.STORAGE)
        }
        throw error
    }

    override fun replace(record: ByteArray) {
        require(record.size <= SourceCatalogLimits.STATE)
        synchronized(guard) {
            val parent = file.baseFile.parentFile ?: throw IOException("Missing catalog directory")
            if (!parent.isDirectory && !parent.mkdirs() && !parent.isDirectory) {
                throw IOException("Cannot create catalog directory")
            }
            val fileOutput = file.startWrite()
            try {
                fileOutput.write(record)
                fileOutput.fd.sync()
                file.finishWrite(fileOutput)
            } catch (error: Throwable) {
                file.failWrite(fileOutput)
                throw error
            }
            // Some Android implementations report the final rename only to logcat. Do not
            // announce a new catalog to the app until its committed record reads back exactly.
            val committed = readVerifiedLength()
            if (committed == null || !MessageDigest.isEqual(committed, record)) {
                throw IOException("Catalog commit verification failed")
            }
        }
    }
}
