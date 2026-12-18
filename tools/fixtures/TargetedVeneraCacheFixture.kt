package com.example.source.js

import com.example.source.js.ManualVeneraRefreshPlan.Installed
import com.example.source.js.ManualVeneraRefreshPlan.Owner
import com.example.source.js.TargetedVeneraCacheContract.IndexSnapshot
import com.example.source.js.TargetedVeneraCacheContract.StaticIdentity
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardCopyOption.REPLACE_EXISTING

private const val PRIMARY = "js_copy_manga"
private const val MULTI = "js_copy_manga_multi_accounts"
private const val PREFIX = "// synthetic cache envelope\n"
private val ids = listOf(PRIMARY, MULTI, "js_hot_manga", "js_picacg", "js_nhentai", "js_ehentai", "js_wnacg",
    "js_jm", "js_hitomi", "js_comick", "js_manwaba", "js_goda", "js_mxs", "js_manhuaren", "js_hcomic", "js_mycomic")

/** Temporary real filesystem + JDK rename adapter; never an Android AtomicFile or actual book source. */
private class Disk(private val folder: Path, private val selected: String) : TargetedVeneraCacheContract.CachePort {
    private val index = folder.resolve("fixture-index.tsv")
    var stageCount = 0
    var commitCount = 0
    var failStage = false
    var failCommit = false
    var loseReadback = false

    init {
        val rows = ids.map { id -> "${id}\tLEGACY_VENERA\told-version\t${id.removePrefix("js_")}.js\t-\tretain-$id" } +
            listOf("js_other_local\tLOCAL_IMPORT\tlocal\ttransfer_local.js\t-\tretain-this")
        Files.writeString(index, rows.joinToString("\n"))
        listOf("copy_manga.js", "copy_manga_multi_accounts.js").forEach {
            Files.writeString(folder.resolve(it), "test-only old saved content ($it)")
        }
    }

    fun indexBytes() = Files.readAllBytes(index)
    fun rows() = Files.readString(index).lines().map { it.split('\t') }
    fun existingFile(name: String): ByteArray = Files.readAllBytes(folder.resolve(name))
    fun mutate(id: String, column: Int, value: String) = writeIndex(rows().map { row ->
        if (row[0] == id) row.toMutableList().apply { this[column] = value } else row
    })
    fun duplicate() = writeIndex(rows().let { rows -> rows + listOf(rows.single { it[0] == selected }) })

    override fun current(): IndexSnapshot {
        val bytes = indexBytes()
        val doc = bytes.toString(Charsets.UTF_8).lines().map { it.split('\t') }
        val fingerprint = doc.singleOrNull { it[0] == selected }?.joinToString("\t")?.toByteArray()?.let(::hash)
        return IndexSnapshot(hash(bytes), fingerprint, doc.map {
            Installed(it[0], Owner.valueOf(it[1]), it[2], it[3], it[4].takeUnless { sha -> sha == "-" })
        })
    }

    override fun stageBlob(filename: String, sha256: String, bytes: ByteArray) {
        if (failStage) throw IOException("Synthetic stage failure")
        check(filename == "venera_$sha256.js" && hash(bytes) == sha256)
        val file = folder.resolve(filename)
        if (!Files.exists(file)) replace(file, bytes)
        check(Files.readAllBytes(file).contentEquals(bytes)); stageCount++
    }

    override fun commitOne(generation: String, old: Installed, next: Installed) {
        check(generation == hash(indexBytes()) && old.sourceId == selected && next.sourceId == selected)
        check(Files.isRegularFile(folder.resolve(next.filename)))
        if (failCommit) throw IOException("Synthetic interruption before index publication")
        val current = rows()
        check(current.single { it[0] == selected }.let { it[2] == old.version && it[3] == old.filename })
        writeIndex(current.map { row -> if (row[0] == selected) row.toMutableList().apply {
            this[2] = next.version; this[3] = next.filename; this[4] = requireNotNull(next.storedSha256)
        } else row })
        commitCount++
        if (loseReadback) throw TargetedVeneraCacheCommitUncertain(IOException("Synthetic readback failure after rename"))
    }

    private fun writeIndex(rows: List<List<String>>) = replace(index, rows.joinToString("\n") { it.joinToString("\t") }.toByteArray())
    private fun replace(path: Path, bytes: ByteArray) {
        val staged = Files.createTempFile(folder, "staged-", ".tmp")
        try { Files.write(staged, bytes); Files.move(staged, path, ATOMIC_MOVE, REPLACE_EXISTING) }
        finally { Files.deleteIfExists(staged) }
    }
}

private fun hash(bytes: ByteArray) = TargetedVeneraCacheContract.sha256(bytes)

private data class Sample(val id: String) {
    val key = id.removePrefix("js_")
    val bytes = "class OwnFixture extends ComicSource {\nkey = '$key';\nversion = 'only-fixture-v2';\nsearch = {load: async () => []};\n}".toByteArray()
    val pin = TargetedVeneraPin(id, key, "a".repeat(40), "$key.js", "only-fixture-v2", hash(bytes))
    val identity = StaticIdentity(key, pin.explicitAstVersion, true) // Injected AST receipt; no JS execution.
    val candidate = TargetedVeneraCandidate(pin.upstreamCommit, pin.upstreamFileName, bytes)
    fun accepted() = requireNotNull(TargetedVeneraCacheContract.verifyRaw(pin, candidate, 4096))
    fun publish(
        disk: Disk,
        old: IndexSnapshot = disk.current(),
        raw: TargetedVeneraCacheContract.PinnedRaw = accepted(),
        parsed: StaticIdentity? = identity,
        patched: StaticIdentity? = identity,
    ) = TargetedVeneraCacheContract.publish(old, raw, parsed, patched, PREFIX, 4096, disk)
}

fun main() {
    val folders = Files.createTempDirectory("targeted-venera-fixture-")
    fun disk(id: String = PRIMARY) = Disk(Files.createTempDirectory(folders, "test-"), id)
    val sample = Sample(PRIMARY)
    val tests = listOf<Pair<String, () -> Unit>>(
        "verified raw pin; reject wrong commit, file, digest, oversize, and non-UTF8" to {
            check(sample.accepted().text.startsWith("class OwnFixture"))
            val bad = byteArrayOf(0xc3.toByte(), 0x28)
            check(TargetedVeneraCacheContract.verifyRaw(sample.pin.copy(upstreamRawSha256 = hash(bad)), sample.candidate.copy(raw = bad), 4096) == null)
            listOf(sample.candidate.copy(commit = "b".repeat(40)), sample.candidate.copy(fileName = "copy_manga_multi_accounts.js"),
                sample.candidate.copy(raw = byteArrayOf(0)), sample.candidate.copy(raw = ByteArray(4097))).forEach {
                check(TargetedVeneraCacheContract.verifyRaw(sample.pin, it, 4096) == null)
            }
        },
        "staging and index writes occur once; exact other 15 and the local record survive" to {
            val target = disk(); val before = target.rows(); val old = target.existingFile("copy_manga.js")
            val result = sample.publish(target)
            check(result == TargetedVeneraCacheResult(TargetedVeneraOutcome.COMMITTED, PRIMARY, "only-fixture-v2"))
            val after = target.rows(); check(after.map { it[0] } == before.map { it[0] })
            check(after.drop(1) == before.drop(1) && after.first()[5] == before.first()[5])
            check(target.stageCount == 1 && target.commitCount == 1)
            val stored = target.existingFile(after[0][3]); check(stored.contentEquals(PREFIX.toByteArray() + sample.bytes))
            check(hash(stored) == after[0][4] && hash(stored) != sample.pin.upstreamRawSha256)
            check(target.existingFile("copy_manga.js").contentEquals(old))
            check(sample.publish(target).outcome == TargetedVeneraOutcome.UNCHANGED && target.commitCount == 1 && target.stageCount == 1)
        },
        "multikey scoping: a multi-account candidate cannot replace ordinary, or vice versa" to {
            val multi = Sample(MULTI); val target = disk(MULTI); val before = target.rows()
            check(TargetedVeneraCacheContract.verifyRaw(multi.pin, sample.candidate, 4096) == null)
            check(multi.publish(target).outcome == TargetedVeneraOutcome.COMMITTED)
            check(target.rows().first() == before.first() && target.rows()[1][2] == multi.identity.explicitVersion)
        },
        "unproved, absent, or changed raw/patched AST declarations cause no staging or index writes" to {
            val target = disk(); val before = target.indexBytes()
            listOf(sample.publish(target, parsed = null), sample.publish(target, patched = null),
                sample.publish(target, parsed = sample.identity.copy(explicitVersion = "1.0.0")),
                sample.publish(target, patched = sample.identity.copy(hasSearch = false)),
                sample.publish(target, patched = sample.identity.copy(key = "copy_manga_multi_accounts"))).forEach {
                check(it.outcome == TargetedVeneraOutcome.STATIC_IDENTITY_MISMATCH)
            }
            check(target.indexBytes().contentEquals(before) && target.stageCount == 0 && target.commitCount == 0)
        },
        "candidate bytes are copied before any filesystem write; mutable provider buffer cannot amend approval" to {
            val original = sample.bytes.copyOf()
            val detached = requireNotNull(TargetedVeneraCacheContract.verifyRaw(sample.pin, sample.candidate.copy(raw = original), 4096))
            original.fill(0)
            val target = disk()
            check(sample.publish(target, raw = detached).outcome == TargetedVeneraOutcome.COMMITTED)
            check(target.existingFile(target.rows()[0][3]).contentEquals(PREFIX.toByteArray() + sample.bytes))
        },
        "selected-row changes and duplicates reject old plans, including unknown selected metadata" to {
            for (alter in listOf<(Disk) -> Unit>({ it.mutate(PRIMARY, 2, "newer local selected revision") },
                { it.mutate(PRIMARY, 5, "unknown metadata changed") }, { it.duplicate() })) {
                val target = disk(); val baseline = target.current(); alter(target); val before = target.indexBytes()
                check(sample.publish(target, baseline).outcome == TargetedVeneraOutcome.STALE_CACHE)
                check(target.indexBytes().contentEquals(before) && target.stageCount == 0 && target.commitCount == 0)
            }
        },
        "parallel unrelated edits survive re-reading current generation before exact-key commit" to {
            val target = disk(); val baseline = target.current()
            target.mutate(MULTI, 2, "updated by independent action")
            target.mutate("js_other_local", 5, "portable transfer changed unknown metadata")
            val now = target.rows()
            check(sample.publish(target, baseline).outcome == TargetedVeneraOutcome.COMMITTED)
            check(target.rows().drop(1) == now.drop(1) && target.commitCount == 1)
        },
        "owned identity rejects local same-key metadata before any staging" to {
            val target = disk(); target.mutate(PRIMARY, 1, "LOCAL_IMPORT"); val before = target.indexBytes()
            check(!TargetedVeneraCacheContract.hasOneOwnedSelection(target.current(), PRIMARY))
            check(sample.publish(target).outcome == TargetedVeneraOutcome.STALE_CACHE)
            check(target.indexBytes().contentEquals(before) && target.stageCount == 0 && target.commitCount == 0)
        },
        "simulated blob or index activation failure leaves the on-disk old index intact" to {
            for (stageFailure in listOf(true, false)) {
                val target = disk(); val before = target.indexBytes()
                target.failStage = stageFailure; target.failCommit = !stageFailure
                check(runCatching { sample.publish(target) }.exceptionOrNull() is IOException)
                check(target.indexBytes().contentEquals(before) && target.commitCount == 0)
                check(target.stageCount == if (stageFailure) 0 else 1)
            }
        },
        "a failure after atomic rename is uncertain and must not be represented as a retained old cache" to {
            val target = disk(); val before = target.indexBytes(); target.loseReadback = true
            check(runCatching { sample.publish(target) }.exceptionOrNull() is TargetedVeneraCacheCommitUncertain)
            check(target.commitCount == 1 && !target.indexBytes().contentEquals(before))
            check(target.rows().first()[2] == sample.identity.explicitVersion)
        },
    )
    tests.forEach { (name, run) -> run(); println("PASS $name") }
    println("Verified ${tests.size}/${tests.size} targeted cache contracts with temporary filesystem atomic renames; no networking, JS evaluation or Android runtime.")
}
