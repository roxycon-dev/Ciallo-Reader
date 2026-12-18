package com.example.source.sync

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.net.Proxy
import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction
import java.security.MessageDigest
import java.util.Locale
import java.util.concurrent.TimeUnit
import java.util.zip.ZipInputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Authenticator
import okhttp3.CookieJar
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject

internal data class DataOnlyDevelopmentBundle(
    val commit: String,
    val manifestBytes: ByteArray,
    val files: Map<String, ByteArray>,
    val ids: Set<String>,
)

/** Fixed development archive reader. It does not install, interpret or execute artifacts. */
internal class DevelopmentSourceBundleFetcher(
    private val fetchArchive: suspend () -> ByteArray = { loadFixedArchive() },
) {
    suspend fun fetch(): DataOnlyDevelopmentBundle {
        val archive = fetchArchive()
        return withContext(Dispatchers.Default) { decodeArchive(archive) }
    }

    internal fun decodeArchive(archive: ByteArray): DataOnlyDevelopmentBundle {
        require(archive.size in 22..MAX_TOTAL) { "Invalid development archive length" }
        val entries = centralDirectory(archive)
        val payload = linkedMapOf<String, ByteArray>()
        val seen = hashSetOf<String>()
        var expanded = 0L
        ZipInputStream(ByteArrayInputStream(archive)).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                val name = safeName(entry.name, entry.isDirectory)
                val central = entries[name] ?: error("Archive local header has no central entry")
                require(seen.add(name) && central.directory == entry.isDirectory && central.method == entry.method) {
                    "Archive entry conflict"
                }
                expanded += central.length.toLong()
                require(expanded <= MAX_TOTAL) { "Development archive expands beyond its limit" }
                val bytes = readBounded(zip, central.length)
                require(bytes.size == central.length) { "Archive entry length differs" }
                zip.closeEntry()
                if (!central.directory && name.startsWith(PREFIX + MIGRATION)) {
                    val relative = name.removePrefix(PREFIX + MIGRATION)
                    require(relative.isNotEmpty()) { "Missing bundle-relative path" }
                    payload[relative] = bytes
                }
            }
        }
        require(seen == entries.keys) { "Missing archive entries" }
        val manifest = payload.remove(MANIFEST) ?: error("Missing development manifest")
        require(sha256(manifest) == MANIFEST_SHA) { "Development manifest hash differs" }
        val readme = payload["README.md"] ?: error("Missing development README")
        require(readme.size == 1100 && sha256(readme) == README_SHA) { "Development README hash differs" }
        val verified = parseVerifiedManifest(manifest)
        require(payload.keys == verified.files.keys + "README.md") { "Development payload paths differ" }
        for ((path, spec) in verified.files) {
            val bytes = payload.getValue(path)
            require(bytes.size == spec.length && sha256(bytes) == spec.sha256) { "Development payload hash differs" }
        }
        return DataOnlyDevelopmentBundle(COMMIT, manifest, payload.toMap(), verified.ids)
    }

    private data class FileSpec(val length: Int, val sha256: String)
    private data class VerifiedManifest(val ids: Set<String>, val files: Map<String, FileSpec>)

    private fun parseVerifiedManifest(bytes: ByteArray): VerifiedManifest {
        val root = JSONObject(utf8(bytes)) // bytes already equal the compiled-in hash
        require(root.get("format") == 1 && root.getString("purpose") == "offline-batch-staging")
        for (flag in listOf("automaticExecution", "runtimeInstallable", "productionChanged", "liveOriginAcceptance")) {
            require(root.get(flag) == false) { "Development manifest requests an active operation" }
        }
        val app = root.getJSONObject("app")
        require(app.getString("repository") == "roxycon-dev/Ciallo-Reader" &&
            app.getString("candidateCommit") == "cd461c49836d7bb517d49a976010fc825383c360" &&
            app.getString("formal304Commit") == "86e0949fae6961d0a5367837089cece6a2e1cd77")
        val files = linkedMapOf<String, FileSpec>()
        val folded = hashMapOf<String, String>()
        fun addSpec(obj: JSONObject): String {
            val path = safeName(obj.getString("path"), false)
            val length = obj.get("bytes")
            val digest = obj.getString("sha256")
            require((path == "legacy-reference-index.v1.json" || path.substringBefore('/') in PAYLOAD_DIRS) &&
                length is Int && length in 0..MAX_FILE && SHA.matches(digest))
            val spec = FileSpec(length, digest)
            val previousName = folded.putIfAbsent(path.lowercase(Locale.ROOT), path)
            require(previousName == null || previousName == path) { "Manifest path collision" }
            val previous = files.putIfAbsent(path, spec)
            require(previous == null || previous == spec) { "Manifest artifact conflict" }
            return path
        }
        val shared = root.getJSONArray("sharedFiles")
        require(shared.length() == 43)
        for (i in 0 until shared.length()) addSpec(shared.getJSONObject(i))
        val sources = root.getJSONArray("sources")
        require(sources.length() == EXPECTED.size)
        val ids = linkedSetOf<String>()
        for (i in 0 until sources.length()) {
            val row = sources.getJSONObject(i)
            val id = row.getString("id")
            val expected = EXPECTED[id] ?: error("Unexpected development source ID")
            require(ids.add(id) && row.getString("kind") == expected.first && row.getString("group") == expected.second)
            val entrypoint = row.getString("entrypoint")
            val artifacts = row.getJSONArray("artifacts")
            require(artifacts.length() in 1..MAX_ENTRIES)
            val paths = hashSetOf<String>()
            for (j in 0 until artifacts.length()) require(paths.add(addSpec(artifacts.getJSONObject(j))))
            require(entrypoint in paths) { "Missing source entrypoint in artifact list" }
            if (expected.second == "legacy") require(paths == setOf("legacy/$id.json"))
        }
        require(ids == EXPECTED.keys && files.size == 144)
        return VerifiedManifest(ids.toSet(), files.toMap())
    }

    private data class ZipSpec(val length: Int, val directory: Boolean, val method: Int)

    /** Do not trust Local File Headers alone: reconcile central names, methods and bounds. */
    private fun centralDirectory(bytes: ByteArray): Map<String, ZipSpec> {
        fun u16(p: Int): Int {
            require(p in 0..bytes.size - 2) { "Truncated ZIP" }
            return (bytes[p].toInt() and 255) or ((bytes[p + 1].toInt() and 255) shl 8)
        }
        fun u32(p: Int): Long = u16(p).toLong() or (u16(p + 2).toLong() shl 16)
        val bottom = maxOf(0, bytes.size - 65557)
        var eocd = bytes.size - 22
        while (eocd >= bottom && (u32(eocd) != 0x06054b50L || eocd + 22 + u16(eocd + 20) != bytes.size)) eocd--
        require(eocd >= bottom && u16(eocd + 4) == 0 && u16(eocd + 6) == 0) { "Missing/split ZIP directory" }
        val count = u16(eocd + 10)
        val start = u32(eocd + 16)
        require(count in 1..MAX_ENTRIES && u16(eocd + 8) == count && start + u32(eocd + 12) == eocd.toLong()) {
            "Invalid ZIP directory bounds"
        }
        var cursor = start.toInt()
        var total = 0L
        val result = linkedMapOf<String, ZipSpec>()
        val folded = hashSetOf<String>()
        val spans = ArrayList<Pair<Long, Long>>(count)
        repeat(count) {
            require(cursor <= eocd - 46 && u32(cursor) == 0x02014b50L) { "Invalid central ZIP record" }
            val flags = u16(cursor + 8)
            val method = u16(cursor + 10)
            val compressed = u32(cursor + 20)
            val length = u32(cursor + 24)
            val nameLen = u16(cursor + 28)
            val after = cursor + 46 + nameLen + u16(cursor + 30) + u16(cursor + 32)
            val local = u32(cursor + 42)
            require((flags and 0x2041) == 0 && method in setOf(0, 8) && length <= MAX_FILE &&
                nameLen in 1..MAX_NAME && after <= eocd && u16(cursor + 34) == 0 && local + 30 <= start)
            total += length
            require(total <= MAX_TOTAL)
            val rawName = bytes.copyOfRange(cursor + 46, cursor + 46 + nameLen)
            val raw = utf8(rawName)
            val directory = raw.endsWith('/')
            val name = safeName(raw, directory)
            require((directory && name == PREFIX.removeSuffix("/")) || name.startsWith(PREFIX)) {
                "Unexpected development archive root"
            }
            // Reject Unix special modes (including symlinks), independent of local-host filesystem.
            val mode = ((u32(cursor + 38) ushr 16) and 0xf000L).toInt()
            require(mode == 0 || if (directory) mode == 0x4000 else mode == 0x8000)
            require(!directory || length == 0L)
            val p = local.toInt()
            require(u32(p) == 0x04034b50L && u16(p + 6) == flags && u16(p + 8) == method && u16(p + 26) == nameLen)
            val rawStart = p + 30
            val dataStart = rawStart.toLong() + nameLen + u16(p + 28)
            require(dataStart + compressed <= start && bytes.copyOfRange(rawStart, rawStart + nameLen).contentEquals(rawName))
            spans.add(local to dataStart + compressed)
            require(folded.add(name.lowercase(Locale.ROOT)) && result.put(name, ZipSpec(length.toInt(), directory, method)) == null) {
                "Duplicate/aliased development archive path"
            }
            cursor = after
        }
        require(cursor == eocd)
        val sorted = spans.sortedBy { it.first }
        require(sorted.zipWithNext().all { (a, b) -> a.second <= b.first }) { "Overlapping ZIP entries" }
        val aliases = hashMapOf<String, Pair<String, Boolean>>()
        fun recordPath(path: String, directory: Boolean) {
            val signature = path to directory
            val previous = aliases.putIfAbsent(path.lowercase(Locale.ROOT), signature)
            require(previous == null || previous == signature) { "Aliased archive path or file shadows directory" }
        }
        for ((name, spec) in result) {
            recordPath(name, spec.directory)
            var parent = name.substringBeforeLast('/', "")
            while (parent.isNotEmpty()) {
                recordPath(parent, directory = true)
                parent = parent.substringBeforeLast('/', "")
            }
        }
        return result
    }

    companion object {
        internal const val COMMIT = "7bee74a7341c582ea3d7df9491c5aff1934c4ee2"
        internal const val MANIFEST_SHA = "0fedad8cefe9047925b732116d3c096dd00439028f8a2eb139ef9ff476202361"
        internal const val README_SHA = "2f32d6ff508021fcd5cbcae5dfe27980a7e2bfa4020f87de5ed4b5fdce653d18"
        private const val ARCHIVE = "https://codeload.github.com/roxycon-dev/Ciallo-Reader-Sources/zip/$COMMIT"
        private const val PREFIX = "Ciallo-Reader-Sources-$COMMIT/"
        private const val MIGRATION = "migration-bundle/"
        private const val MANIFEST = "whole-source-index.json"
        private const val MAX_TOTAL = 8 * 1024 * 1024
        private const val MAX_FILE = 1024 * 1024
        private const val MAX_ENTRIES = 1024
        private const val MAX_NAME = 384
        private val SHA = Regex("[a-f0-9]{64}")
        private val RESERVED = Regex("(?i)(?:con|prn|aux|nul|com[1-9]|lpt[1-9])(?:\\..*)?")
        private val PAYLOAD_DIRS = setOf("native", "comics", "legacy")
        private val EXPECTED = buildMap<String, Pair<String, String>> {
            for (id in listOf("alicesw", "auto_novel", "biquge_co", "copymanga_novel", "dingdian888", "fanqie", "ihuaben", "ixdzs8", "quanben", "sfacg", "sudugu", "wenku8_library", "xbookcn", "xyuzhaiwu")) put(id, "novel" to "native")
            put("zlibrary", "ebook" to "native")
            for (id in listOf("js_aimanhua", "js_bilimanga", "js_nineteen", "js_pufei", "js_vomic", "js_xipi", "mangadex")) put(id, "comic" to "owned-comic")
            for (id in listOf("js_comick", "js_copy_manga", "js_copy_manga_multi_accounts", "js_ehentai", "js_goda", "js_hcomic", "js_hitomi", "js_hot_manga", "js_jm", "js_manhuaren", "js_manwaba", "js_mxs", "js_mycomic", "js_nhentai", "js_picacg", "js_wnacg")) put(id, "comic" to "legacy")
        }

        private fun safeName(raw: String, directory: Boolean): String {
            require(raw.length in 1..MAX_NAME && raw.endsWith('/') == directory)
            val name = if (directory) raw.dropLast(1) else raw
            val segments = name.split('/')
            require(segments.size <= 48 && segments.all { part ->
                part.isNotEmpty() && part != "." && part != ".." && !part.endsWith('.') && !part.endsWith(' ') &&
                    !RESERVED.matches(part) && part.none { it.isISOControl() || it in "\\:<>*?\"|" }
            }) { "Unsafe development archive path" }
            return name
        }

        private fun utf8(bytes: ByteArray): String = Charsets.UTF_8.newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT)
            .decode(ByteBuffer.wrap(bytes)).toString()

        private fun sha256(bytes: ByteArray): String = MessageDigest.getInstance("SHA-256").digest(bytes)
            .joinToString("") { (it.toInt() and 255).toString(16).padStart(2, '0') }

        private fun readBounded(input: InputStream, limit: Int): ByteArray {
            require(limit in 0..MAX_TOTAL)
            val out = ByteArrayOutputStream(minOf(limit, 8192))
            val buffer = ByteArray(minOf(limit + 1, 8192))
            while (true) {
                val n = input.read(buffer)
                if (n < 0) return out.toByteArray()
                require(n > 0 && n <= limit - out.size()) { "Development input exceeds its bound" }
                out.write(buffer, 0, n)
            }
        }

        private val client by lazy {
            OkHttpClient.Builder()
                .cookieJar(CookieJar.NO_COOKIES).authenticator(Authenticator.NONE).proxyAuthenticator(Authenticator.NONE)
                .proxy(Proxy.NO_PROXY).followRedirects(false).followSslRedirects(false).retryOnConnectionFailure(false)
                .connectTimeout(10, TimeUnit.SECONDS).readTimeout(15, TimeUnit.SECONDS).callTimeout(45, TimeUnit.SECONDS)
                .build()
        }

        private suspend fun loadFixedArchive(): ByteArray = withContext(Dispatchers.IO) {
            val request = Request.Builder().url(ARCHIVE).header("Accept-Encoding", "identity").get().build()
            client.newCall(request).execute().use { response ->
                require(response.code == 200 && response.request.url.toString() == ARCHIVE) { "Development archive unavailable" }
                require(response.header("Content-Encoding")?.equals("identity", ignoreCase = true) != false)
                val body = response.body ?: error("Development archive has no body")
                require(body.contentLength() in -1L..MAX_TOTAL.toLong())
                body.byteStream().use { readBounded(it, MAX_TOTAL) }
            }
        }
    }
}
