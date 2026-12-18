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
import java.security.MessageDigest
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class ManagedNativeNovelBatchATest {
    @Test fun sameInstancesApplyTwoCompiledCatalogsAcrossReaderAndDiscovery() =
        execute("all", ManagedNativeNovelBatchAContract.Case.entries.toSet())
    @Test fun ihuabenCore() = execute("ihuaben-core", setOf(ManagedNativeNovelBatchAContract.Case.HUA_CORE))
    @Test fun ihuabenDiscover() = execute("ihuaben-discover", setOf(ManagedNativeNovelBatchAContract.Case.HUA_DISCOVER))
    @Test fun sfacgCore() = execute("sfacg-core", setOf(ManagedNativeNovelBatchAContract.Case.SF_CORE))
    @Test fun sfacgDiscover() = execute("sfacg-discover", setOf(ManagedNativeNovelBatchAContract.Case.SF_DISCOVER))

    private fun execute(label: String, cases: Set<ManagedNativeNovelBatchAContract.Case>) {
        runBlocking {
            val context = ApplicationProvider.getApplicationContext<Application>()
            val test = InstrumentationRegistry.getInstrumentation()
            fun asset(revision: Int) = test.context.assets.open("catalog-v2-batch-a-revision-$revision.json").use { it.readBytes() }
            val store = File(context.noBackupFilesDir, "batch-a-native-" + UUID.randomUUID())
            try {
                val surface = when (cases.singleOrNull()) {
                    ManagedNativeNovelBatchAContract.Case.HUA_CORE, ManagedNativeNovelBatchAContract.Case.SF_CORE -> BatchAProof.Surface.CORE
                    ManagedNativeNovelBatchAContract.Case.HUA_DISCOVER, ManagedNativeNovelBatchAContract.Case.SF_DISCOVER -> BatchAProof.Surface.DISCOVER_MODEL
                    else -> null // The collector targets one source and surface in each run.
                }
                val report = ManagedNativeNovelBatchAContract(context, AndroidSourceCatalogStorage(store))
                    .run(asset(21), asset(22), cases) { source, operation, installed, result ->
                        if (surface != null) BatchAProof.observed(source, surface, operation, installed, result)
                    }
                if (InstrumentationRegistry.getArguments().getString("catalogProof") == "true") {
                    val apkSha = MessageDigest.getInstance("SHA-256")
                    File(context.applicationInfo.sourceDir).inputStream().buffered().use { stream ->
                        val buffer = ByteArray(64 * 1024)
                        while (true) {
                            val count = stream.read(buffer)
                            if (count < 0) break
                            apkSha.update(buffer, 0, count)
                        }
                    }
                    val emulator = android.os.Build.FINGERPRINT.startsWith("generic") || android.os.Build.MODEL.contains("sdk_gphone")
                    report.put("origin", if (emulator) "android-emulator-controlled" else "android-device-controlled")
                    report.put("apkSha256", apkSha.digest().hexLower())
                    val file = File(requireNotNull(context.getExternalFilesDir(null)), "batch-a-native-novel-$label-proof.json")
                    file.writeText(report.toString(), Charsets.UTF_8)
                }
            } finally {
                AtomicFile(store).delete()
            }
        }
    }
}
