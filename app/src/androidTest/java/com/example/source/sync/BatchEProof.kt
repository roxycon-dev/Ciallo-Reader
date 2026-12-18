package com.example.source.sync

import android.content.Context
import android.os.Build
import android.util.AtomicFile
import androidx.test.core.app.ApplicationProvider
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.security.MessageDigest
import org.json.JSONObject

/**
 * Test-only receipt envelope. Callers must run the real operation and check its expected result
 * before recording the actual returned semantics. This records hashes only, not result content.
 * Deliberately cannot emit Compose, production-run or live-upstream proof.
 */
internal object BatchEProof {
    enum class Surface(val argument: String, val label: String, val origin: String) {
        CORE("core", "android-core", "android-emulator-controlled"),
        DISCOVER_MODEL("discoverModel", "android-discover-model", "android-emulator-controlled-model"),
    }

    private val sourceIds = setOf("alicesw", "xyuzhaiwu")
    private val core = setOf("search", "detail", "catalog", "chapterText", "chapterPages", "download")
    private val discover = setOf(
        "discoverCategory", "discoverRanking", "discoverRecommendation", "discoverUpdates",
        "discoverPagination", "discoverDetail", "discoverRead", "discoverDownload",
    )
    private val tokenPattern = Regex("[0-9a-f]{32}")
    private val digestPattern = Regex("[0-9a-f]{64}")
    private val context: Context get() = ApplicationProvider.getApplicationContext()
    private val installedApkSha by lazy {
        val digest = MessageDigest.getInstance("SHA-256")
        File(context.applicationInfo.sourceDir).inputStream().buffered().use { input ->
            val bytes = ByteArray(64 * 1024)
            while (true) {
                val count = input.read(bytes)
                if (count < 0) break
                if (count > 0) digest.update(bytes, 0, count)
            }
        }
        hex(digest.digest())
    }

    /** With no collector arguments, normal instrumented tests still run but emit no proof. */
    fun observed(
        sourceId: String,
        surface: Surface,
        operation: String,
        installedCatalog: ByteArray,
        observedSemantics: String,
    ) {
        val args = InstrumentationRegistry.getArguments()
        val token = args.getString("batchEProofToken") ?: return
        require(tokenPattern.matches(token))
        val expectedApk = requireNotNull(args.getString("batchEApkSha256"))
        require(digestPattern.matches(expectedApk) && installedApkSha == expectedApk)
        require(sourceId in sourceIds && sourceId == args.getString("batchESourceId"))
        require(surface.argument == args.getString("batchESurface"))
        require(operation in if (surface == Surface.CORE) core else discover)
        when (sourceId) {
            "alicesw" -> require(operation in if (surface == Surface.CORE) setOf("search") else
                setOf("discoverCategory", "discoverRanking", "discoverUpdates", "discoverPagination"))
            "xyuzhaiwu" -> require(surface == Surface.CORE && operation in setOf("search", "detail", "catalog", "chapterText"))
        }
        require(Build.PRODUCT.startsWith("sdk_gphone") || Build.HARDWARE in setOf("ranchu", "goldfish")) {
            "Batch E receipts require the dedicated Android emulator"
        }
        val proven = observedSemantics.toByteArray(Charsets.UTF_8)
        require(proven.size in 1..64 * 1024 && installedCatalog.size in 1..256 * 1024)
        val catalog = JSONObject(installedCatalog.toString(Charsets.UTF_8))
        val revision = catalog.getInt("revision")
        require(revision == 63 || revision == 64)
        val catalogSources = catalog.getJSONArray("sources")
        require((0 until catalogSources.length()).any { catalogSources.getJSONObject(it).getString("id") == sourceId })
        val storage = requireNotNull(context.getExternalFilesDir(null)).canonicalFile
        val folder = File(storage, "batch-e-proof-$token")
        require(folder.canonicalFile.parentFile == storage)
        check(folder.isDirectory || folder.mkdir())
        val target = File(folder, "$operation-$revision.json")
        require(!target.exists())
        val row = JSONObject().put("sourceId", sourceId).put("operation", operation)
            .put("revision", revision).put("catalogSha256", digest(installedCatalog))
            .put("apkSha256", installedApkSha).put("resultDigest", digest(proven))
            .put("outcome", "success").put("runToken", token).put("origin", surface.origin)
            .put("surface", surface.label).put("uiTested", false)
        val atomic = AtomicFile(target)
        val output = atomic.startWrite()
        try {
            output.write(row.toString().toByteArray(Charsets.UTF_8))
            atomic.finishWrite(output)
        } catch (e: Exception) {
            atomic.failWrite(output)
            throw e
        }
    }

    private fun digest(bytes: ByteArray) = hex(MessageDigest.getInstance("SHA-256").digest(bytes))
    private fun hex(bytes: ByteArray): String = bytes.joinToString("") { "%02x".format(it.toInt() and 0xff) }
}
