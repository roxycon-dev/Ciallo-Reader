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
internal object BatchBProof {
    enum class Surface(val argument: String, val label: String, val origin: String) {
        CORE("core", "android-core", "android-emulator-controlled"),
        DISCOVER_MODEL("discoverModel", "android-discover-model", "android-emulator-controlled-model"),
    }

    private val sourceIds = setOf("wenku8_library", "auto_novel", "copymanga_novel", "js_pufei", "js_nineteen")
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
        downloadWitness: JSONObject? = null,
    ) {
        val args = InstrumentationRegistry.getArguments()
        val token = args.getString("batchBProofToken") ?: return
        require(tokenPattern.matches(token))
        val expectedApk = requireNotNull(args.getString("batchBApkSha256"))
        require(digestPattern.matches(expectedApk) && installedApkSha == expectedApk)
        require(sourceId in sourceIds && sourceId == args.getString("batchBSourceId"))
        require(surface.argument == args.getString("batchBSurface"))
        require(operation in if (surface == Surface.CORE) core else discover)
        if (sourceId == "wenku8_library") {
            require(operation !in setOf("chapterText", "chapterPages", "discoverRead"))
        } else {
            require(operation !in setOf("download", "discoverDownload"))
        }
        if (sourceId == "copymanga_novel") require(surface == Surface.CORE)
        require(Build.PRODUCT.startsWith("sdk_gphone") || Build.HARDWARE in setOf("ranchu", "goldfish")) {
            "Batch B receipts require the dedicated Android emulator"
        }
        val proven = observedSemantics.toByteArray(Charsets.UTF_8)
        require(proven.size in 1..64 * 1024 && installedCatalog.size in 1..256 * 1024)
        val catalog = JSONObject(installedCatalog.toString(Charsets.UTF_8))
        val revision = catalog.getInt("revision")
        require(revision == 31 || revision == 32)
        val catalogSources = catalog.getJSONArray("sources")
        require((0 until catalogSources.length()).any { catalogSources.getJSONObject(it).getString("id") == sourceId })
        val storage = requireNotNull(context.getExternalFilesDir(null)).canonicalFile
        val folder = File(storage, "batch-b-proof-$token")
        require(folder.canonicalFile.parentFile == storage)
        check(folder.isDirectory || folder.mkdir())
        val target = File(folder, "$operation-$revision.json")
        require(!target.exists())
        val row = JSONObject().put("sourceId", sourceId).put("operation", operation)
            .put("revision", revision).put("catalogSha256", digest(installedCatalog))
            .put("apkSha256", installedApkSha).put("resultDigest", digest(proven))
            .put("outcome", "success").put("runToken", token).put("origin", surface.origin)
            .put("surface", surface.label).put("uiTested", false)
        val isDownload = operation == "download" || operation == "discoverDownload"
        require((downloadWitness != null) == isDownload)
        if (downloadWitness != null) {
            val keys = downloadWitness.keys().asSequence().toSet()
            require(keys == setOf("bookId", "resolvedUrl", "downloadedEpubSha256", "epubValidated", "guardEnforced"))
            val bookId = downloadWitness.get("bookId")
            val resolvedUrl = downloadWitness.get("resolvedUrl")
            val epubSha = downloadWitness.get("downloadedEpubSha256")
            require(bookId is String && Regex("[1-9][0-9]{0,8}").matches(bookId))
            require(epubSha is String && digestPattern.matches(epubSha))
            val route = if (revision == 31) "download" else "download.epub"
            require(resolvedUrl == "https://wenku8.ywy.moe/api/books/$bookId/$route")
            require(downloadWitness.get("epubValidated") == true && downloadWitness.get("guardEnforced") == true)
            row.put("downloadWitness", downloadWitness)
        }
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
