package com.example.source.sync

import android.system.Os
import android.system.OsConstants
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.io.RandomAccessFile
import java.security.MessageDigest
import java.util.Collections
import java.util.Locale
import java.util.UUID
import org.json.JSONArray
import org.json.JSONObject

/** A private inspection-only snapshot. Inventory maps release paths to opaque SHA-256 object names.
 * The manifest itself is objects/<manifestSha256>.blob. Do not pass stored bytes to a runtime. */
internal data class WholeSourcePreviewSnapshot(
    val commit: String,
    val ids: Set<String>,
    val manifestSha256: String,
    val fileCount: Int,
    val root: File,
)

/**
 * The fetcher authenticates the commit, manifest and data artifacts. This independent store
 * protects publication against partial writes and detects damage on reopen. The private
 * activation journal appends with a same-directory rename; it never overwrites the last
 * good marker. Contents are opaque .blob objects; they cannot be loaded as repository scripts. No existing
 * source cache, registry or credentials are touched.
 * Called on an IO thread with a newly dedicated app-private directory.
 */
internal class WholeSourcePreviewStore(
    private val directory: File,
    private val syncDirectory: (File) -> Unit = ::syncPreviewDirectory,
) {
    private data class Expected(val sha256: String, val length: Int)
    private data class Verified(val marker: File, val snapshot: WholeSourcePreviewSnapshot)

    fun install(bundle: DataOnlyDevelopmentBundle): WholeSourcePreviewSnapshot {
        require(commitPattern.matches(bundle.commit)) { "Invalid development commit" }
        val ids = bundle.ids.toSortedSet()
        require(ids.size == ID_COUNT && ids.all(idPattern::matches)) { "Expected all 38 stable source IDs" }
        val manifest = bundle.manifestBytes.copyOf()
        require(manifest.size in 1..MAX_FILE) { "Invalid development bundle manifest size" }
        require(bundle.files.size in ID_COUNT..MAX_FILES) { "Invalid development bundle file count" }
        require(bundle.files.values.all { it.size in 1..MAX_FILE } &&
            bundle.files.values.sumOf { it.size.toLong() } <= MAX_PAYLOAD) { "Development bundle is too large" }
        val files = bundle.files.toSortedMap().mapValues { (path, bytes) ->
            require(artifactPath(path)) { "Invalid development artifact path" }
            bytes.copyOf()
        }
        require(files.size in ID_COUNT..MAX_FILES && files.values.all { it.size in 1..MAX_FILE } &&
            files.values.sumOf { it.size.toLong() } <= MAX_PAYLOAD) { "Invalid development payload" }
        val manifestDigest = sha256(manifest)
        val entries = files.mapValues { (_, bytes) -> Expected(sha256(bytes), bytes.size) }
        require(manifestMatches(manifest, ids, entries)) { "Development artifact set does not match the manifest" }
        val inventory = encodeInventory(bundle.commit, manifestDigest, manifest.size, ids, entries)
        return locked(create = true) { root ->
            val snapshots = makeDir(checked(root, "snapshots"))
            val activations = makeDir(checked(root, "activations"))
            syncDirectory(root)
            val old = findReadable(snapshots, activations)
            if (old?.snapshot?.commit == bundle.commit) {
                val committed = read(checked(old.snapshot.root, INVENTORY), MAX_FILE)
                if (!MessageDigest.isEqual(committed, inventory)) throw IOException("Development commit identifies different artifacts")
                return@locked old.snapshot
            }
            val nonce = UUID.randomUUID().toString().replace("-", "")
            val name = bundle.commit + "-" + nonce
            val staging = makeDir(checked(snapshots, "stage-$nonce"))
            val target = checked(snapshots, name)
            val stageMarker = checked(activations, "stage-$nonce")
            val mark = checked(activations, nextMarkerName(activations))
            var published = false
            try {
                val objects = makeDir(checked(staging, "objects"))
                val saved = hashSetOf<String>()
                fun put(hash: String, body: ByteArray) {
                    if (saved.add(hash)) write(checked(objects, "$hash.blob"), body)
                }
                put(manifestDigest, manifest)
                for ((path, body) in files) put(entries.getValue(path).sha256, body)
                write(checked(staging, INVENTORY), inventory)
                val inventoryDigest = sha256(inventory)
                val staged = verify(staging, bundle.commit, inventoryDigest)
                if (staged.ids != ids || staged.fileCount != files.size + 1) throw IOException("Development preview readback differs")
                syncDirectory(objects)
                syncDirectory(staging)
                if (!staging.renameTo(target)) throw IOException("Cannot commit development preview directory")
                syncDirectory(snapshots)
                val result = verify(target, bundle.commit, inventoryDigest)
                write(stageMarker, "$name\n$inventoryDigest\n".encodeToByteArray())
                if (!stageMarker.renameTo(mark)) throw IOException("Cannot publish development preview generation")
                published = true
                syncDirectory(activations)
                // Only now delete older entries. Keep the immediately preceding *readable* generation,
                // not necessarily the previous marker, which may point at damaged data.
                prune(snapshots, activations, setOf(mark.name, old?.marker?.name), setOf(name, old?.snapshot?.root?.name))
                result
            } catch (failure: Exception) {
                if (published) {
                    mark.delete()
                    runCatching { syncDirectory(activations) }
                }
                removeOwnedTree(staging, snapshots)
                removeOwnedTree(target, snapshots)
                stageMarker.delete()
                throw failure
            }
        } ?: throw IOException("Cannot initialize development preview storage")
    }

    fun current(): WholeSourcePreviewSnapshot? = locked(create = false) { root ->
        val snapshots = checked(root, "snapshots")
        val activations = checked(root, "activations")
        if (!snapshots.isDirectory || !activations.isDirectory) null
        else findReadable(snapshots, activations)?.snapshot
    }

    private fun findReadable(snapshots: File, activations: File): Verified? {
        for (name in activationNames(activations).sortedDescending()) {
            try {
                val marker = checked(activations, name)
                val parts = read(marker, 160).decodeToString(throwOnInvalidSequence = true).split('\n')
                if (parts.size != 3 || !snapshotPattern.matches(parts[0]) ||
                    !shaPattern.matches(parts[1]) || parts[2].isNotEmpty()) continue
                val home = checked(snapshots, parts[0])
                if (!home.isDirectory) continue
                val snapshot = verify(home, parts[0].substringBefore('-'), parts[1])
                return Verified(marker, snapshot)
            } catch (_: IOException) {
                // Torn/corrupt data is not a usable generation; keep looking for an older good copy.
            } catch (_: IllegalArgumentException) {
                // Invalid pointer, path or JSON string.
            } catch (_: org.json.JSONException) {
                // Malformed local inventory.
            }
        }
        return null
    }

    private fun verify(home: File, commit: String, inventorySha: String): WholeSourcePreviewSnapshot {
        val raw = read(checked(home, INVENTORY), MAX_FILE)
        if (sha256(raw) != inventorySha) throw IOException("Development preview inventory is damaged")
        val inv = JSONObject(raw.decodeToString(throwOnInvalidSequence = true))
        if (inv.getInt("schema") != 1 || inv.getString("commit") != commit) throw IOException("Wrong development preview identity")
        val objects = checked(home, "objects")
        if (!objects.isDirectory) throw IOException("Missing development objects")
        val digest = inv.getString("manifestSha256")
        val manifestSize = inv.getInt("manifestBytes")
        if (!shaPattern.matches(digest) || manifestSize !in 1..MAX_FILE) throw IOException("Invalid development manifest record")
        val manifest = read(checked(objects, "$digest.blob"), manifestSize)
        if (manifest.size != manifestSize || sha256(manifest) != digest) throw IOException("Development manifest is damaged")
        val array = inv.getJSONArray("ids")
        if (array.length() != ID_COUNT) throw IOException("Incomplete development source list")
        val ids = linkedSetOf<String>()
        for (i in 0 until array.length()) {
            val id = array.getString(i)
            if (!idPattern.matches(id) || !ids.add(id)) throw IOException("Invalid stored development source ID")
        }
        val list = inv.getJSONArray("files")
        if (list.length() !in ID_COUNT..MAX_FILES) throw IOException("Incomplete development file list")
        val expected = linkedMapOf<String, Expected>()
        var size = 0L
        for (i in 0 until list.length()) {
            val entry = list.getJSONObject(i)
            val path = entry.getString("path")
            val hash = entry.getString("sha256")
            val bytes = entry.getInt("bytes")
            if (!artifactPath(path) || !shaPattern.matches(hash) || bytes !in 1..MAX_FILE ||
                expected.put(path, Expected(hash, bytes)) != null) throw IOException("Invalid stored development record")
            size += bytes
            if (size > MAX_PAYLOAD) throw IOException("Development payload exceeds size limit")
        }
        if (!manifestMatches(manifest, ids, expected)) throw IOException("Stored development inventory no longer matches manifest")
        val blobs = linkedMapOf(digest to manifestSize)
        for ((hash, length) in expected.values) {
            val previous = blobs.put(hash, length)
            if (previous != null && previous != length) throw IOException("Incompatible development object lengths")
        }
        val observed = objects.list() ?: throw IOException("Unreadable development objects")
        if (observed.size != blobs.size || observed.toSet() != blobs.keys.mapTo(hashSetOf()) { "$it.blob" })
            throw IOException("Unexpected development objects")
        for ((hash, bytes) in blobs) {
            if (hash == digest) continue
            val file = checked(objects, "$hash.blob")
            val contents = read(file, bytes)
            if (contents.size != bytes || sha256(contents) != hash) throw IOException("Development object is damaged")
        }
        return WholeSourcePreviewSnapshot(commit, Collections.unmodifiableSet(ids), digest, expected.size + 1, home)
    }

    private fun manifestMatches(manifest: ByteArray, ids: Set<String>, entries: Map<String, Expected>): Boolean {
        val obj = JSONObject(manifest.decodeToString(throwOnInvalidSequence = true))
        val declared = linkedMapOf<String, Expected>()
        fun collect(list: JSONArray): Boolean {
            if (list.length() > MAX_FILES) return false
            for (i in 0 until list.length()) {
                val item = list.getJSONObject(i)
                val path = item.getString("path")
                val keyed = Expected(item.getString("sha256"), item.getInt("bytes"))
                if (!artifactPath(path) || path == "README.md" || path == "whole-source-index.json" ||
                    !shaPattern.matches(keyed.sha256) || keyed.length !in 1..MAX_FILE) return false
                val existing = declared.put(path, keyed)
                if (existing != null && existing != keyed || declared.size > MAX_FILES) return false
            }
            return true
        }
        if (!collect(obj.getJSONArray("sharedFiles"))) return false
        val sources = obj.getJSONArray("sources")
        if (sources.length() != ID_COUNT) return false
        val seen = linkedSetOf<String>()
        for (i in 0 until sources.length()) {
            val source = sources.getJSONObject(i)
            val id = source.getString("id")
            if (!idPattern.matches(id) || !seen.add(id) || !collect(source.getJSONArray("artifacts"))) return false
        }
        return seen == ids && "README.md" in entries && entries.filterKeys { it != "README.md" } == declared
    }

    private fun encodeInventory(
        commit: String, manifestDigest: String, manifestSize: Int, ids: Set<String>, entries: Map<String, Expected>,
    ): ByteArray {
        val records = JSONArray()
        entries.forEach { (path, value) ->
            records.put(JSONObject().put("path", path).put("bytes", value.length).put("sha256", value.sha256))
        }
        val items = JSONArray()
        ids.forEach { items.put(it) }
        return JSONObject().put("schema", 1).put("commit", commit).put("manifestSha256", manifestDigest)
            .put("manifestBytes", manifestSize).put("ids", items).put("files", records).toString().encodeToByteArray()
    }

    private fun prune(snapshots: File, activations: File, markers: Set<String?>, retained: Set<String?>) {
        // Garbage collection must never turn an already verified publication into an error.
        runCatching {
            for (name in activationNames(activations)) if (name !in markers) checked(activations, name).delete()
            for (name in snapshots.list().orEmpty()) {
                if ((snapshotPattern.matches(name) || stagingPattern.matches(name)) && name !in retained)
                    removeOwnedTree(checked(snapshots, name), snapshots)
            }
            for (name in activations.list().orEmpty()) if (stagingPattern.matches(name)) checked(activations, name).delete()
        }
    }

    private fun removeOwnedTree(file: File, parent: File) {
        // Only descendants of the app-owned supplied parent. Never follow symbolic links.
        runCatching {
            if (file.canonicalFile != File(parent.canonicalFile, file.name)) return
            if (file.isDirectory) file.list().orEmpty().forEach { name ->
                removeOwnedTree(checked(file, name), file)
            }
            file.delete()
        }
    }

    private fun activationNames(folder: File): List<String> = folder.list().orEmpty().asList()
        .filter { markerPattern.matches(it) }.also {
            if (it.size > MAX_MARKERS) throw IOException("Too many development activation records")
        }

    private fun nextMarkerName(folder: File): String {
        val high = activationNames(folder).maxOrNull()?.toLongOrNull() ?: 0L
        if (high >= MAX_SEQUENCE) throw IOException("Development preview generation exhausted")
        return String.format(Locale.ROOT, "%018d", high + 1)
    }

    private fun checked(parent: File, name: String): File {
        require(name.isNotEmpty() && name != "." && name != ".." && '/' !in name && '\\' !in name && '\u0000' !in name)
        val expected = File(parent.canonicalFile, name)
        val candidate = File(parent, name)
        if (candidate.canonicalFile != expected) throw IOException("Invalid development path")
        return expected
    }

    private fun <T> locked(create: Boolean, operation: (File) -> T): T? = synchronized(writerMutex) {
        val absolute = directory.absoluteFile
        val parent = absolute.parentFile ?: throw IOException("Missing development directory parent")
        val root = checked(parent, absolute.name)
        if (!root.exists() && !create) return@synchronized null
        if (create) {
            makeDir(root)
            syncDirectory(parent.canonicalFile)
        } else if (!root.isDirectory) return@synchronized null
        val lock = checked(root, "write-lock")
        RandomAccessFile(lock, "rw").use { access -> access.channel.lock().use { operation(root) } }
    }

    private fun makeDir(file: File): File {
        if (!file.isDirectory && !file.mkdir() && !file.isDirectory) throw IOException("Cannot create development directory")
        return file
    }

    private fun write(file: File, body: ByteArray) {
        if (!file.createNewFile()) throw IOException("Development preview file already exists")
        FileOutputStream(file).use { output ->
            output.write(body)
            output.flush()
            output.fd.sync()
        }
    }

    private fun read(file: File, cap: Int): ByteArray {
        val bytes = file.length()
        if (!file.isFile || bytes !in 1..cap.toLong()) throw IOException("Invalid development file size")
        FileInputStream(file).use { input ->
            val result = ByteArray(bytes.toInt())
            var offset = 0
            while (offset < result.size) {
                val count = input.read(result, offset, result.size - offset)
                if (count < 0) throw IOException("Incomplete development file")
                offset += count
            }
            if (input.read() != -1) throw IOException("Development file size changed")
            return result
        }
    }

    companion object {
        private const val ID_COUNT = 38
        private const val MAX_FILES = 256
        private const val MAX_FILE = 512 * 1024
        private const val MAX_PAYLOAD = 8 * 1024 * 1024L
        private const val MAX_MARKERS = 1024
        private const val MAX_SEQUENCE = 999_999_999_999_999_999L
        private const val INVENTORY = "inventory.json"
        private val writerMutex = Any()
        private val commitPattern = Regex("[0-9a-f]{40}")
        private val shaPattern = Regex("[0-9a-f]{64}")
        private val idPattern = Regex("[a-z][a-z0-9_]{0,63}")
        private val segmentPattern = Regex("[A-Za-z0-9_][A-Za-z0-9_.-]{0,95}")
        private val snapshotPattern = Regex("[0-9a-f]{40}-[0-9a-f]{32}")
        private val markerPattern = Regex("[0-9]{18}")
        private val stagingPattern = Regex("stage-[0-9a-f]{32}")

        private fun artifactPath(path: String): Boolean {
            if (path == "comics/.gitattributes") return true
            val segments = path.split('/')
            return path.length in 3..240 && segments.size in 1..12 && segments.all(segmentPattern::matches) &&
                segments.none { it.contains("..") || it.endsWith('.') }
        }

        private fun sha256(raw: ByteArray): String = MessageDigest.getInstance("SHA-256").digest(raw)
            .joinToString("") { "%02x".format(Locale.ROOT, it.toInt() and 0xff) }
    }
}

/** Directory renames must be committed as well as individual data file contents. API 21+. */
private fun syncPreviewDirectory(path: File) {
    try {
        val fd = Os.open(path.path, OsConstants.O_RDONLY or OsConstants.O_CLOEXEC, 0)
        try {
            if (!OsConstants.S_ISDIR(Os.fstat(fd).st_mode)) throw IOException("Development path is not a directory")
            Os.fsync(fd)
        } finally {
            Os.close(fd)
        }
    } catch (error: android.system.ErrnoException) {
        throw IOException("Cannot make development preview directory durable", error)
    }
}
