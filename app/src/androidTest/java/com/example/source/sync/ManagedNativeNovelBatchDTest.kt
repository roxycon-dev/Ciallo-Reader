package com.example.source.sync

import android.app.Application
import android.util.AtomicFile
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class ManagedNativeNovelBatchDTest {
    @Test fun xbookcnCore() = execute(ManagedNativeNovelBatchDContract.Case.XBOOK_CORE, BatchDProof.Surface.CORE)
    @Test fun xbookcnDiscover() = execute(ManagedNativeNovelBatchDContract.Case.XBOOK_DISCOVER, BatchDProof.Surface.DISCOVER_MODEL)
    @Test fun zlibraryMetadata() = execute(ManagedNativeNovelBatchDContract.Case.ZLIB_METADATA, BatchDProof.Surface.CORE)

    private fun execute(case: ManagedNativeNovelBatchDContract.Case, surface: BatchDProof.Surface) {
        runBlocking {
            val application = ApplicationProvider.getApplicationContext<Application>()
            val instrument = InstrumentationRegistry.getInstrumentation()
            fun asset(revision: Int) = instrument.context.assets
                .open("catalog-v2-batch-d-revision-$revision.json").use { it.readBytes() }
            val store = File(application.noBackupFilesDir, "batch-d-catalog-${UUID.randomUUID()}")
            try {
                ManagedNativeNovelBatchDContract(application, AndroidSourceCatalogStorage(store), application.cacheDir)
                    .run(asset(51), asset(52), setOf(case)) { id, operation, installed, observed ->
                        BatchDProof.observed(id, surface, operation, installed, observed)
                    }
            } finally {
                AtomicFile(store).delete()
            }
        }
    }
}
