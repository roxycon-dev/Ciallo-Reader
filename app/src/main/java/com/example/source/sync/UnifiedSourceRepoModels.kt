package com.example.source.sync

import com.example.source.BookSource
import com.example.source.js.JsSourceKind
import com.example.source.network.DirectRouteCodec
import com.example.source.network.DirectRouteTable
import org.json.JSONObject
import java.security.MessageDigest

internal enum class UnifiedSourceRuntime { JS, NATIVE }

internal enum class UnifiedSourceStatus { ACTIVE, PAUSED, REMOVED }

internal data class UnifiedSourceEntry(
    val id: String,
    val name: String,
    val kind: JsSourceKind,
    val runtime: UnifiedSourceRuntime,
    val status: UnifiedSourceStatus,
    val version: String,
    val scriptPath: String?,
    val sha256: String?,
    val size: Int,
    val adult: Boolean,
    val loginRequired: Boolean,
    val insecureTls: Boolean,
    val supportsWholeBookEpub: Boolean,
    val supportsInlineArtwork: Boolean,
    val supportsSearch: Boolean,
    val supportsDownload: Boolean,
    val minEngine: Int,
)

internal data class UnifiedDirectRoutesRef(
    val path: String,
    val revision: Int,
    val sha256: String,
    val size: Int,
)

internal data class UnifiedSourceRepoManifest(
    val schema: String,
    val revision: Int,
    val version: String? = null,
    val minEngine: Int,
    val generatedAt: String?,
    val sources: List<UnifiedSourceEntry>,
    val directRoutes: UnifiedDirectRoutesRef? = null,
)

internal data class UnifiedRepoSnapshot(
    val revision: Int,
    val version: String? = null,
    val activeSources: List<BookSource>,
    val pausedIds: Set<String>,
    val removedIds: Set<String>,
    val wholeBookNovelIds: Set<String>,
    val totalEntries: Int,
    val directRoutes: DirectRouteTable? = null,
)

internal object UnifiedSourceRepoCodec {
    const val SCHEMA_V6 = "ciallo-source-repo/v6"
    const val CURRENT_ENGINE = 6
    const val MAX_MANIFEST_BYTES = 1024 * 1024
    const val MAX_SCRIPT_BYTES = 512 * 1024

    private val SAFE_ID = Regex("""^[a-z0-9][a-z0-9_]{0,63}$""")
    private val SAFE_DISPLAY_VERSION = Regex("""^[0-9]{4}\.[0-9]{2}\.[0-9]{2}\.[0-9]{2}$|^[0-9]{8}\.[0-9]{1,6}$""")
    private val SHA256_HEX = Regex("""^[0-9a-f]{64}$""")
    private val CLASS_DECL = Regex("""class\s+[A-Za-z_${'$'}][\w${'$'}]*\s+extends\s+(?:ComicSource|NovelSource)\b""")

    fun decode(bytes: ByteArray): UnifiedSourceRepoManifest {
        if (bytes.size > MAX_MANIFEST_BYTES) {
            throw SourceCatalogSyncException(SourceCatalogSyncFailure.InvalidCatalog)
        }
        val root = try {
            JSONObject(bytes.toString(Charsets.UTF_8))
        } catch (_: Exception) {
            throw SourceCatalogSyncException(SourceCatalogSyncFailure.InvalidCatalog)
        }
        val schema = root.optString("schema")
        if (schema != SCHEMA_V6) {
            throw SourceCatalogSyncException(SourceCatalogSyncFailure.IncompatibleCatalog)
        }
        val minEngine = root.optInt("minEngine", -1)
        if (minEngine < 1 || minEngine > CURRENT_ENGINE) {
            throw SourceCatalogSyncException(SourceCatalogSyncFailure.IncompatibleCatalog)
        }
        val revision = root.optInt("revision", -1)
        if (revision < 1) {
            throw SourceCatalogSyncException(SourceCatalogSyncFailure.InvalidCatalog)
        }
        val arr = root.optJSONArray("sources")
            ?: throw SourceCatalogSyncException(SourceCatalogSyncFailure.InvalidCatalog)
        val entries = ArrayList<UnifiedSourceEntry>(arr.length())
        val seenIds = HashSet<String>(arr.length())
        for (i in 0 until arr.length()) {
            val obj = arr.optJSONObject(i)
                ?: throw SourceCatalogSyncException(SourceCatalogSyncFailure.InvalidCatalog)
            val id = obj.optString("id").trim()
            if (!SAFE_ID.matches(id) || !seenIds.add(id)) {
                throw SourceCatalogSyncException(SourceCatalogSyncFailure.InvalidCatalog)
            }
            val name = obj.optString("name").trim().ifBlank { id }
            val kind = when (obj.optString("kind").trim().lowercase()) {
                "comic" -> JsSourceKind.COMIC
                "novel" -> JsSourceKind.NOVEL
                "ebook" -> JsSourceKind.EBOOK
                else -> throw SourceCatalogSyncException(SourceCatalogSyncFailure.InvalidCatalog)
            }
            val runtime = when (obj.optString("runtime").trim().lowercase()) {
                "js" -> UnifiedSourceRuntime.JS
                "native" -> UnifiedSourceRuntime.NATIVE
                else -> throw SourceCatalogSyncException(SourceCatalogSyncFailure.InvalidCatalog)
            }
            val status = when (obj.optString("status", "active").trim().lowercase()) {
                "active" -> UnifiedSourceStatus.ACTIVE
                "paused" -> UnifiedSourceStatus.PAUSED
                "removed" -> UnifiedSourceStatus.REMOVED
                else -> throw SourceCatalogSyncException(SourceCatalogSyncFailure.InvalidCatalog)
            }
            val entryMinEngine = obj.optInt("minEngine", minEngine)
            if (entryMinEngine < 1 || entryMinEngine > CURRENT_ENGINE) {
                throw SourceCatalogSyncException(SourceCatalogSyncFailure.IncompatibleCatalog)
            }
            val scriptPath = obj.optString("script").trim().ifBlank { null }
            val sha256 = obj.optString("sha256").trim().lowercase().ifBlank { null }
            val size = obj.optInt("size", 0)
            if (runtime == UnifiedSourceRuntime.JS && status != UnifiedSourceStatus.REMOVED) {
                if (scriptPath == null || scriptPath.startsWith("/") || scriptPath.contains("..") ||
                    scriptPath.contains('\\') || sha256 == null || !SHA256_HEX.matches(sha256) ||
                    size <= 0 || size > MAX_SCRIPT_BYTES
                ) {
                    throw SourceCatalogSyncException(SourceCatalogSyncFailure.InvalidCatalog)
                }
            }
            entries += UnifiedSourceEntry(
                id = id,
                name = name,
                kind = kind,
                runtime = runtime,
                status = status,
                version = obj.optString("version", "1.0.0").trim().ifBlank { "1.0.0" },
                scriptPath = scriptPath,
                sha256 = sha256,
                size = size,
                adult = obj.optBoolean("adult", false),
                loginRequired = obj.optBoolean("loginRequired", false),
                insecureTls = obj.optBoolean("insecureTls", false),
                supportsWholeBookEpub = obj.optBoolean("supportsWholeBookEpub", kind == JsSourceKind.NOVEL),
                supportsInlineArtwork = obj.optBoolean("supportsInlineArtwork", false),
                supportsSearch = obj.optBoolean("supportsSearch", true),
                supportsDownload = obj.optBoolean("supportsDownload", true),
                minEngine = entryMinEngine,
            )
        }
        val directRoutes = root.optJSONObject("directRoutes")?.let { routesObj ->
            val path = routesObj.optString("path").trim()
            val rev = routesObj.optInt("revision", -1)
            val sha = routesObj.optString("sha256").trim().lowercase()
            val size = routesObj.optInt("size", 0)
            if (path.isEmpty() || path.startsWith("/") || path.contains("..") || path.contains('\\') ||
                rev < 1 || !SHA256_HEX.matches(sha) || size !in 1..DirectRouteCodec.MAX_BYTES
            ) {
                throw SourceCatalogSyncException(SourceCatalogSyncFailure.InvalidCatalog)
            }
            UnifiedDirectRoutesRef(path = path, revision = rev, sha256 = sha, size = size)
        }
        val version = listOf(root.optString("displayVersion"), root.optString("version"))
            .map { it.trim() }
            .firstOrNull { SAFE_DISPLAY_VERSION.matches(it) }
        return UnifiedSourceRepoManifest(
            schema = schema,
            revision = revision,
            version = version,
            minEngine = minEngine,
            generatedAt = root.optString("generatedAt").ifBlank { null },
            sources = entries,
            directRoutes = directRoutes,
        )
    }

    fun sha256Hex(bytes: ByteArray): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
        val out = StringBuilder(digest.size * 2)
        for (b in digest) {
            out.append(((b.toInt() ushr 4) and 0xF).toString(16))
            out.append((b.toInt() and 0xF).toString(16))
        }
        return out.toString()
    }

    fun isValidScript(bytes: ByteArray, expectedSha256: String, expectedSize: Int): Boolean {
        if (bytes.isEmpty() || bytes.size > MAX_SCRIPT_BYTES) return false
        if (expectedSize > 0 && bytes.size != expectedSize) return false
        if (sha256Hex(bytes) != expectedSha256) return false
        val text = bytes.toString(Charsets.UTF_8)
        return CLASS_DECL.containsMatchIn(text)
    }

    fun isValidDirectRoutes(bytes: ByteArray, ref: UnifiedDirectRoutesRef): DirectRouteTable? {
        if (bytes.isEmpty() || bytes.size > DirectRouteCodec.MAX_BYTES) return null
        if (ref.size > 0 && bytes.size != ref.size) return null
        if (sha256Hex(bytes) != ref.sha256) return null
        val table = runCatching { DirectRouteCodec.decode(bytes) }.getOrNull() ?: return null
        return table.takeIf { it.revision == ref.revision }
    }
}
