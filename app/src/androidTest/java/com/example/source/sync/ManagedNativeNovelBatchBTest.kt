package com.example.source.sync

import android.app.Application
import android.net.Uri
import android.util.AtomicFile
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.data.AppDatabase
import com.example.data.EpubParser
import kotlinx.coroutines.runBlocking
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class ManagedNativeNovelBatchBTest {
    @Test fun wenku8Core() = execute(ManagedNativeNovelBatchBContract.Case.WENKU_CORE, BatchBProof.Surface.CORE)
    @Test fun wenku8Discover() = execute(ManagedNativeNovelBatchBContract.Case.WENKU_DISCOVER, BatchBProof.Surface.DISCOVER_MODEL)
    @Test fun noveliaCore() = execute(ManagedNativeNovelBatchBContract.Case.NOVELIA_CORE, BatchBProof.Surface.CORE)
    @Test fun noveliaDiscover() = execute(ManagedNativeNovelBatchBContract.Case.NOVELIA_DISCOVER, BatchBProof.Surface.DISCOVER_MODEL)

    private fun execute(case: ManagedNativeNovelBatchBContract.Case, surface: BatchBProof.Surface) {
        runBlocking {
            val app = ApplicationProvider.getApplicationContext<Application>()
            val instrumentation = InstrumentationRegistry.getInstrumentation()
            fun asset(revision: Int) = instrumentation.context.assets
                .open("catalog-v2-batch-b-revision-$revision.json").use { it.readBytes() }
            val store = File(app.noBackupFilesDir, "batch-b-catalog-${UUID.randomUUID()}")
            val db = if (case in setOf(ManagedNativeNovelBatchBContract.Case.WENKU_CORE, ManagedNativeNovelBatchBContract.Case.WENKU_DISCOVER)) {
                Room.inMemoryDatabaseBuilder(app, AppDatabase::class.java).build()
            } else null
            try {
                suspend fun importOwnedEpub(file: File, title: String, expected: String) {
                    val dao = requireNotNull(db).bookDao()
                    val book = EpubParser.importEpub(app, Uri.fromFile(file), file.name, dao).getOrThrow()
                    check(book.title == title)
                    val chapters = dao.getChaptersListForBook(book.id)
                    check(chapters.size == 1 && expected in chapters.single().content)
                }
                val importer = if (db != null) ::importOwnedEpub else null
                ManagedNativeNovelBatchBContract(app, AndroidSourceCatalogStorage(store), app.cacheDir, importer)
                    .run(asset(31), asset(32), setOf(case)) { id, op, installed, observed, downloadWitness ->
                        BatchBProof.observed(id, surface, op, installed, observed, downloadWitness)
                    }
            } finally {
                db?.close()
                AtomicFile(store).delete()
            }
        }
    }
}
