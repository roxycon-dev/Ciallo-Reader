package com.example.source.sync

import android.app.Application
import android.util.AtomicFile
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.ui.fanqieOfficialReaderUrl
import kotlinx.coroutines.runBlocking
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class ManagedNativeNovelBatchCTest {
    @Test fun ixdzs8Core() = execute(ManagedNativeNovelBatchCContract.Case.IX_CORE, BatchCProof.Surface.CORE)
    @Test fun ixdzs8Discover() = execute(ManagedNativeNovelBatchCContract.Case.IX_DISCOVER, BatchCProof.Surface.DISCOVER_MODEL)
    @Test fun fanqieCore() = execute(ManagedNativeNovelBatchCContract.Case.FQ_CORE, BatchCProof.Surface.CORE)
    @Test fun fanqieDiscover() = execute(ManagedNativeNovelBatchCContract.Case.FQ_DISCOVER, BatchCProof.Surface.DISCOVER_MODEL)

    private fun execute(case: ManagedNativeNovelBatchCContract.Case, surface: BatchCProof.Surface) {
        runBlocking {
            val app = ApplicationProvider.getApplicationContext<Application>()
            val instrumentation = InstrumentationRegistry.getInstrumentation()
            fun asset(revision: Int) = instrumentation.context.assets
                .open("catalog-v2-batch-c-revision-$revision.json").use { it.readBytes() }
            val store = File(app.noBackupFilesDir, "batch-c-catalog-${UUID.randomUUID()}")
            try {
                ManagedNativeNovelBatchCContract(app, AndroidSourceCatalogStorage(store))
                    .run(asset(41), asset(42), setOf(case)) { id, operation, installed, observed ->
                        if (id == "fanqie" && operation == "catalog") {
                            val canonicalChapter = observed.substringBefore('|')
                            check(fanqieOfficialReaderUrl(id, canonicalChapter, false) == null)
                            check(fanqieOfficialReaderUrl(id, canonicalChapter, true) == canonicalChapter)
                        }
                        BatchCProof.observed(id, surface, operation, installed, observed)
                    }
            } finally {
                AtomicFile(store).delete()
            }
        }
    }
}
