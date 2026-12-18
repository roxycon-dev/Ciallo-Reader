package com.example.source.js

import org.junit.Assert.*
import org.junit.Test

class ConfirmedVeneraArtifactTest {
    private val key = "copy_manga"
    private val version = "1.4.3"
    private val marker = "// EASYREADER_RAW_SOURCE_V28\n"
    private fun owned(versionLabel: String, text: String) = """
        class OwnedFixture extends ComicSource {
          key = "$key"; version = "$versionLabel";
          search = { load: async () => ({ comics: [{ title: "$text" }], maxPage: 1 }) };
        }
    """.trimIndent()
    private fun digest(raw: String) = TargetedVeneraCacheContract.sha256(raw.toByteArray(Charsets.UTF_8))
    private fun filename(wrapped: String) = "venera_${digest(wrapped)}.js"
    private fun pinFor(raw: String) = TargetedVeneraPin("js_$key", key, "1".repeat(40), "$key.js", version, digest(raw))

    @Test fun sameVersionCommitConfirmsOnlyTheExactSelectedRawAndWrappedArtifact() {
        val original = owned(version, "Old fixture")
        val next = owned(version, "新合成作品")
        val pin = pinFor(next)
        val cache = TestPort(ManualVeneraRefreshPlan.Installed(
            pin.sourceId, ManualVeneraRefreshPlan.Owner.LEGACY_VENERA, version, filename(marker + original),
            digest(marker + original),
        ))
        val raw = checkNotNull(TargetedVeneraCacheContract.verifyRaw(pin,
            TargetedVeneraCandidate(pin.upstreamCommit, pin.upstreamFileName, next.toByteArray()), 20_000))
        val declaration = TargetedVeneraCacheContract.StaticIdentity(key, version, true)
        assertEquals(TargetedVeneraOutcome.COMMITTED, TargetedVeneraCacheContract.publish(
            cache.current(), raw, declaration, declaration, marker, 20_000, cache,
        ).outcome)
        val (file, body) = checkNotNull(cache.staged)
        assertTrue(TargetedVeneraCacheContract.matchesInstalledArtifact(pin, key, version, file, body, marker))
        assertFalse(TargetedVeneraCacheContract.matchesInstalledArtifact(
            pin, key, version, filename(marker + original), marker + original, marker))
        assertFalse(TargetedVeneraCacheContract.matchesInstalledArtifact(
            pin, key, version, file, marker + original, marker))
    }

    @Test fun confirmedCopyUpdateRejectsWrongVersionWrongEditionAndUnwrappedBytes() {
        val next = owned(version, "Owned")
        val pin = pinFor(next)
        val wrapped = marker + next
        assertFalse(TargetedVeneraCacheContract.matchesInstalledArtifact(pin, key, "1.4.2", filename(wrapped), wrapped, marker))
        assertFalse(TargetedVeneraCacheContract.matchesInstalledArtifact(
            pin, "copy_manga_multi_accounts", version, filename(wrapped), wrapped, marker))
        assertFalse(TargetedVeneraCacheContract.matchesInstalledArtifact(pin, key, version, filename(next), next, marker))
        assertFalse(TargetedVeneraCacheContract.matchesInstalledArtifact(pin, key, version, "$key.js", wrapped, marker))
    }

    @Test fun reloadReadsOnlyTheConfirmedKeyAndKeepsPriorProviderOnReplacementOrRollback() {
        val raw = owned(version, "Owned")
        val pin = pinFor(raw)
        val wrapped = marker + raw
        val priorRaw = owned(version, "Previously loaded")
        val oldWrapped = marker + priorRaw
        val reads = mutableListOf<String>()
        val constructed = mutableListOf<String>()
        var current: TargetedVeneraPin? = pin
        var local = mapOf(
            key to TargetedVeneraCacheContract.ReloadSnapshot(key, version, filename(wrapped), wrapped, "new provider"),
            "copy_manga_multi_accounts" to TargetedVeneraCacheContract.ReloadSnapshot(
                "copy_manga_multi_accounts", version, filename(oldWrapped), oldWrapped, "unrelated provider"),
        )
        fun load(duringRead: () -> Unit = {}) = TargetedVeneraCacheContract.loadConfirmedSnapshot(
            pin, marker, activePin = { current },
            readSelected = { requested -> reads += requested; local[requested].also { duringRead() } },
            construct = { snapshot -> constructed += snapshot.row; assertEquals(wrapped, snapshot.body); snapshot.row },
        )
        assertEquals("new provider", load())
        assertEquals(listOf(key), reads)
        assertEquals(listOf("new provider"), constructed)

        var installed = "previous running provider"
        local = local + (key to TargetedVeneraCacheContract.ReloadSnapshot(
            key, version, filename(oldWrapped), oldWrapped, "wrong same version"))
        load()?.let { installed = it }
        assertEquals("previous running provider", installed)
        assertEquals(listOf(key, key), reads)
        assertEquals(listOf("new provider"), constructed)

        current = null
        assertNull(load())
        assertEquals(2, reads.size)
        current = pin
        local = local + (key to TargetedVeneraCacheContract.ReloadSnapshot(
            key, version, filename(wrapped), wrapped, "new provider"))
        assertNull(load { current = null })
        assertEquals(listOf(key, key, key), reads)
        assertEquals(listOf("new provider"), constructed)
    }

    private class TestPort(private var row: ManualVeneraRefreshPlan.Installed) : TargetedVeneraCacheContract.CachePort {
        var staged: Pair<String, String>? = null
        override fun current() = TargetedVeneraCacheContract.IndexSnapshot("generation", "selected-row", listOf(row))
        override fun stageBlob(filename: String, sha256: String, bytes: ByteArray) {
            assertEquals(sha256, TargetedVeneraCacheContract.sha256(bytes))
            staged = filename to bytes.decodeToString()
        }
        override fun commitOne(generation: String, old: ManualVeneraRefreshPlan.Installed, next: ManualVeneraRefreshPlan.Installed) {
            assertEquals("generation", generation)
            assertEquals(row, old)
            assertEquals(staged?.first, next.filename)
            row = next
        }
    }
}
