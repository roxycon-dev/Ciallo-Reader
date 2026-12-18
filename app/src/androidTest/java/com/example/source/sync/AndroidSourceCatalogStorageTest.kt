package com.example.source.sync

import android.util.AtomicFile
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.util.UUID
import org.junit.Assert.assertArrayEquals
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class AndroidSourceCatalogStorageTest {
    @Test fun interruptedStagingRecoversLastCommittedRecordOnReopen() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val base = File(context.cacheDir, "source-sync-storage-test-" + UUID.randomUUID())
        try {
            val one = "previous-complete".toByteArray()
            val two = "next-complete".toByteArray()
            AndroidSourceCatalogStorage(base).replace(one)
            // Reproduce only the on-disk state of death during staging, not a device kill.
            AtomicFile(base).startWrite().use { staged ->
                staged.write("interrupted".toByteArray())
                staged.fd.sync()
            }
            val reopened = AndroidSourceCatalogStorage(base)
            assertArrayEquals(one, reopened.read())
            reopened.replace(two)
            assertArrayEquals(two, AndroidSourceCatalogStorage(base).read())
        } finally {
            AtomicFile(base).delete()
        }
    }
}
