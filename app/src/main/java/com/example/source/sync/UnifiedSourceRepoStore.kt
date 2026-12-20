package com.example.source.sync

import android.content.Context
import com.example.source.network.DirectRouteCodec
import com.example.source.network.DirectRouteTable
import java.io.File
import java.io.IOException

internal data class VerifiedUnifiedRepo(
    val manifest: UnifiedSourceRepoManifest,
    val scriptsBySha: Map<String, String>,
    val manifestDigest: String,
    val directRoutes: DirectRouteTable? = null,
)

/**
 * Atomic, rollback-safe disk store for `v6` unified repo manifests and verified JS blobs.
 * Blobs are content-addressed under `blobs/<sha256>.js`.
 */
internal class UnifiedSourceRepoStore(
    private val rootDir: File,
) {
    constructor(context: Context) : this(File(context.noBackupFilesDir, "unified_source_repo_v6"))

    private val activeManifestFile = File(rootDir, "active-manifest.json")
    private val previousManifestFile = File(rootDir, "previous-manifest.json")
    private val blobsDir = File(rootDir, "blobs")
    private val ioLock = Any()

    fun loadActive(): VerifiedUnifiedRepo? = synchronized(ioLock) {
        readVerified(activeManifestFile) ?: readVerified(previousManifestFile)
    }

    fun cachedBlobBytes(sha256: String, expectedSize: Int): ByteArray? = synchronized(ioLock) {
        val file = blobFile(sha256)
        if (!file.isFile) return null
        val bytes = try {
            file.readBytes()
        } catch (_: IOException) {
            return null
        }
        return if (UnifiedSourceRepoCodec.isValidScript(bytes, sha256, expectedSize)) bytes else null
    }

    fun cachedDirectRoutesBytes(sha256: String, expectedSize: Int): ByteArray? = synchronized(ioLock) {
        val file = routesBlobFile(sha256)
        if (!file.isFile) return null
        val bytes = try {
            file.readBytes()
        } catch (_: IOException) {
            return null
        }
        if (bytes.isEmpty() || bytes.size > DirectRouteCodec.MAX_BYTES) return null
        if (expectedSize > 0 && bytes.size != expectedSize) return null
        return if (UnifiedSourceRepoCodec.sha256Hex(bytes) == sha256) bytes else null
    }

    fun commit(
        manifestBytes: ByteArray,
        manifest: UnifiedSourceRepoManifest,
        scriptsBySha: Map<String, ByteArray>,
        directRoutesBytes: ByteArray? = null,
    ): VerifiedUnifiedRepo = synchronized(ioLock) {
        if (!blobsDir.exists() && !blobsDir.mkdirs()) {
            throw SourceCatalogSyncException(SourceCatalogSyncFailure.Storage)
        }
        // 1. Write and verify all required blobs before updating active-manifest.json.
        val resolvedScripts = HashMap<String, String>(scriptsBySha.size)
        for (entry in manifest.sources) {
            if (entry.runtime != UnifiedSourceRuntime.JS || entry.status == UnifiedSourceStatus.REMOVED) continue
            val sha = entry.sha256 ?: throw SourceCatalogSyncException(SourceCatalogSyncFailure.InvalidCatalog)
            val raw = scriptsBySha[sha] ?: cachedBlobBytes(sha, entry.size)
                ?: throw SourceCatalogSyncException(SourceCatalogSyncFailure.InvalidCatalog)
            if (!UnifiedSourceRepoCodec.isValidScript(raw, sha, entry.size)) {
                throw SourceCatalogSyncException(SourceCatalogSyncFailure.InvalidCatalog)
            }
            val target = blobFile(sha)
            if (cachedBlobBytes(sha, entry.size) == null) {
                writeAtomically(target, raw)
            }
            resolvedScripts[sha] = raw.toString(Charsets.UTF_8)
        }
        val verifiedRoutes = manifest.directRoutes?.let { ref ->
            val raw = directRoutesBytes ?: cachedDirectRoutesBytes(ref.sha256, ref.size)
                ?: throw SourceCatalogSyncException(SourceCatalogSyncFailure.InvalidCatalog)
            val table = UnifiedSourceRepoCodec.isValidDirectRoutes(raw, ref)
                ?: throw SourceCatalogSyncException(SourceCatalogSyncFailure.InvalidCatalog)
            if (cachedDirectRoutesBytes(ref.sha256, ref.size) == null) {
                writeAtomically(routesBlobFile(ref.sha256), raw)
            }
            table
        }
        // 2. Rotate active -> previous, then atomically replace active.
        val existingActive = if (activeManifestFile.isFile) runCatching { activeManifestFile.readBytes() }.getOrNull() else null
        if (existingActive != null && existingActive.isNotEmpty()) {
            runCatching { writeAtomically(previousManifestFile, existingActive) }
        }
        writeAtomically(activeManifestFile, manifestBytes)
        pruneUnreferencedBlobs()
        return VerifiedUnifiedRepo(
            manifest = manifest,
            scriptsBySha = resolvedScripts,
            manifestDigest = UnifiedSourceRepoCodec.sha256Hex(manifestBytes),
            directRoutes = verifiedRoutes,
        )
    }

    private fun readVerified(file: File): VerifiedUnifiedRepo? {
        if (!file.isFile) return null
        val bytes = try {
            file.readBytes()
        } catch (_: IOException) {
            return null
        }
        val manifest = try {
            UnifiedSourceRepoCodec.decode(bytes)
        } catch (_: SourceCatalogSyncException) {
            return null
        }
        val scripts = HashMap<String, String>()
        for (entry in manifest.sources) {
            if (entry.runtime != UnifiedSourceRuntime.JS || entry.status == UnifiedSourceStatus.REMOVED) continue
            val sha = entry.sha256 ?: return null
            val blob = cachedBlobBytes(sha, entry.size) ?: return null
            scripts[sha] = blob.toString(Charsets.UTF_8)
        }
        val verifiedRoutes = manifest.directRoutes?.let { ref ->
            val raw = cachedDirectRoutesBytes(ref.sha256, ref.size) ?: return null
            UnifiedSourceRepoCodec.isValidDirectRoutes(raw, ref) ?: return null
        }
        return VerifiedUnifiedRepo(
            manifest = manifest,
            scriptsBySha = scripts,
            manifestDigest = UnifiedSourceRepoCodec.sha256Hex(bytes),
            directRoutes = verifiedRoutes,
        )
    }

    private fun blobFile(sha256: String): File = File(blobsDir, "$sha256.js")
    private fun routesBlobFile(sha256: String): File = File(blobsDir, "$sha256.routes.json")

    private fun writeAtomically(target: File, data: ByteArray) {
        val parent = target.parentFile ?: throw SourceCatalogSyncException(SourceCatalogSyncFailure.Storage)
        if (!parent.exists() && !parent.mkdirs()) {
            throw SourceCatalogSyncException(SourceCatalogSyncFailure.Storage)
        }
        val tmp = File(parent, "${target.name}.${System.nanoTime()}.tmp")
        try {
            tmp.writeBytes(data)
            if (target.exists() && !target.delete()) {
                // On Windows or locked FS overwrite fallback
                tmp.copyTo(target, overwrite = true)
                tmp.delete()
                return
            }
            if (!tmp.renameTo(target)) {
                tmp.copyTo(target, overwrite = true)
                tmp.delete()
            }
        } catch (_: IOException) {
            runCatching { tmp.delete() }
            throw SourceCatalogSyncException(SourceCatalogSyncFailure.Storage)
        }
    }

    private fun pruneUnreferencedBlobs() {
        val keepShas = HashSet<String>()
        val keepRouteShas = HashSet<String>()
        for (manifestFile in listOf(activeManifestFile, previousManifestFile)) {
            if (!manifestFile.isFile) continue
            val parsed = runCatching { UnifiedSourceRepoCodec.decode(manifestFile.readBytes()) }.getOrNull() ?: continue
            parsed.sources.mapNotNullTo(keepShas) { it.sha256 }
            parsed.directRoutes?.sha256?.let { keepRouteShas.add(it) }
        }
        blobsDir.listFiles()?.forEach { f ->
            val name = f.name
            if (name.endsWith(".js") && name.removeSuffix(".js") !in keepShas) {
                runCatching { f.delete() }
            } else if (name.endsWith(".routes.json") && name.removeSuffix(".routes.json") !in keepRouteShas) {
                runCatching { f.delete() }
            }
        }
    }
}
