package com.example.source.sync

import java.io.ByteArrayInputStream
import java.io.IOException
import org.junit.Assert.*
import org.junit.Test

class SourceCatalogSecurityTest {
    private val verifier = SourceCatalogVerifier { sources: String ->
        check(sources.startsWith("[") && "forbidden" !in sources)
        sources
    }

    @Test fun plainCatalogBytesAndDigestAreExact() {
        val payload = payload(1)
        val verified = verifier.verify(payload.toByteArray())
        assertEquals(1, verified.revision)
        assertEquals("[{\"id\":\"example\"}]", verified.sources)
        assertEquals(sha256(payload.toByteArray()).hexLower(), verified.payloadSha256Hex)
        reason(SourceCatalogRejectReason.MALFORMED) {
            verifier.verify("""{"format":1,"keyId":"old","payload":"","signature":""}""".toByteArray())
        }
    }

    @Test fun runtimeSchemaDoesNotChangeTheLegacyChannelContract() {
        val old = payload(1).toByteArray()
        val runtime = payload(1)
            .replace("\"schema\":1", "\"schema\":2")
            .replace("\"minEngine\":1", "\"minEngine\":2")
            .replace("\"maxEngine\":1", "\"maxEngine\":2").toByteArray()
        val v2 = SourceCatalogVerifier(engine = 2, schema = 2) { it }
        assertEquals(1, v2.verify(runtime).revision)
        reason(SourceCatalogRejectReason.MALFORMED) { verifier.verify(runtime) }
        reason(SourceCatalogRejectReason.MALFORMED) { v2.verify(old) }
    }

    @Test fun unrelatedSourceUpdatesDoNotInvalidateDiscoveryEntries() {
        val initial = """[{"id":"one","kind":"comic"},{"id":"two","kind":"comic"}]"""
        val revised = """[{"id":"one","kind":"comic","availability":"paused"},{"id":"two","kind":"comic"}]"""
        val old = sourceEntryFingerprints(initial)
        val next = sourceEntryFingerprints(revised)
        assertEquals(2, old.size)
        assertNotEquals(old.first(), next.first())
        assertEquals(old.last(), next.last())
    }

    @Test fun invalidTransitionDoesNotReplaceTheCurrentRecord() {
        val storage = FakeStorage()
        val protectedStore = SourceCatalogStore(storage, verifier) { old, next ->
            old == next
        }
        assertTrue(protectedStore.install(payload(1).toByteArray()).changed)
        val previous = requireNotNull(storage.read())
        reason(SourceCatalogRejectReason.INVALID_SOURCES) {
            protectedStore.install(payload(2).replace("example", "different").toByteArray())
        }
        assertArrayEquals(previous, storage.read())
        assertEquals(1, protectedStore.current()?.revision)
        assertTrue(protectedStore.install(payload(2).toByteArray()).changed)
        assertEquals(2, protectedStore.current()?.revision)
    }

    @Test fun exactJsonShapeAndScalarEncodingFailClosed() {
        val wire = plain(payload(1)).toString(Charsets.UTF_8)
        for (bad in listOf(
            wire.replace("\"schema\":1", "\"schema\":1,\"\\u0073chema\":1"),
            wire.replace("\"schema\":1", "\"schema\":1.0"),
            wire.replace("\"schema\":1", "\"schema\":01"),
            wire.replace("\"schema\":1", "\"schema\":1,\"different\":null"),
            "$wire{}",
            "\uFEFF$wire"
        )) reason(SourceCatalogRejectReason.MALFORMED) { verifier.verify(bad.toByteArray()) }
        val invalidUtf8 = wire.toByteArray().also { it[0] = 0xC0.toByte() }
        reason(SourceCatalogRejectReason.MALFORMED) { verifier.verify(invalidUtf8) }

        for (badPayload in listOf(
            payload(1).replace("\"revision\":1", "\"revision\":1,\"revision\":2"),
            payload(1).replace("\"revision\":1", "\"revision\":2147483648"),
            payload(1).replace("\"revision\":1", "\"revision\":0"),
            payload(1).replace("\"channel\":\"stable\"", "\"channel\":\"preview\""),
            payload(1, source = """[{"id":"a","\u0069d":"b"}]"""),
            payload(1, source = """[{"title":"\uD800"}]"""),
            payload(1, source = "[".repeat(27) + "0" + "]".repeat(27)),
            payload(1, source = """{"id":"example"}""")
        )) reason(SourceCatalogRejectReason.MALFORMED) { verifier.verify(plain(badPayload)) }
    }

    @Test fun schemaAndCompatibilityCheckPrecedeInstallation() {
        val disk = FakeStorage()
        val store = SourceCatalogStore(disk, verifier)
        store.install(plain(payload(1)))
        reason(SourceCatalogRejectReason.INCOMPATIBLE) {
            store.install(plain(payload(2).replace("\"minEngine\":1,\"maxEngine\":1", "\"minEngine\":2,\"maxEngine\":2")))
        }
        reason(SourceCatalogRejectReason.INVALID_SOURCES) {
            store.install(plain(payload(2, source = "[\"forbidden\"]")))
        }
        assertEquals(1, disk.writes)
        assertEquals(1, store.current()?.revision)
    }

    @Test fun failedAtomicReplaceDoesNotLoseCurrentAndReopeningRejectsReplay() {
        val disk = FakeStorage()
        val store = SourceCatalogStore(disk, verifier)
        val v1 = plain(payload(1))
        val v2 = plain(payload(2))
        assertTrue(store.install(v1).changed)
        disk.failAfterStaging = true
        reason(SourceCatalogRejectReason.STORAGE) { store.install(v2) }
        assertEquals(1, SourceCatalogStore(disk, verifier).current()?.revision)
        disk.failAfterStaging = false
        assertTrue(store.install(v2).changed)
        val restart = SourceCatalogStore(disk, verifier)
        assertEquals(2, restart.current()?.revision)
        assertFalse(restart.install(v2).changed)
        reason(SourceCatalogRejectReason.ROLLBACK) { restart.install(v1) }
        reason(SourceCatalogRejectReason.EQUIVOCATION) {
            restart.install(plain(payload(2, source = "[{\"id\":\"different\"}]")))
        }
        assertEquals(2, disk.writes)
    }

    @Test fun tornCurrentRecoversPreviousButCannotLowerRememberedRevision() {
        val disk = FakeStorage()
        val store = SourceCatalogStore(disk, verifier)
        val v4 = plain(payload(4))
        val v5 = plain(payload(5))
        store.install(v4)
        store.install(v5)
        disk.committed = checkNotNull(disk.committed).dropLast(12).toByteArray()
        val reopening = SourceCatalogStore(disk, verifier)
        assertEquals(4, reopening.current()?.revision)
        reason(SourceCatalogRejectReason.ROLLBACK) { reopening.install(v4) }
        reason(SourceCatalogRejectReason.EQUIVOCATION) {
            reopening.install(plain(payload(5, source = "[]")))
        }
        assertTrue(reopening.install(v5).changed)
        assertEquals(5, reopening.current()?.revision)
    }

    @Test fun corruptEnvelopeFallsBackAndOversizedReadsNeverRetainNewData() {
        val disk = FakeStorage()
        val store = SourceCatalogStore(disk, verifier)
        store.install(plain(payload(1)))
        store.install(plain(payload(2)))
        disk.committed = checkNotNull(disk.committed).copyOf().also { it[it.size - 5] = 0 }
        assertEquals(1, SourceCatalogStore(disk, verifier).current()?.revision)
        reason(SourceCatalogRejectReason.TOO_LARGE) {
            store.install(ByteArray(SourceCatalogLimits.PAYLOAD + 1))
        }
        reason(SourceCatalogRejectReason.TOO_LARGE) {
            ByteArrayInputStream(ByteArray(129)).readCatalogBounded(128)
        }
        assertEquals(128, ByteArrayInputStream(ByteArray(128)).readCatalogBounded(128).size)
        reason(SourceCatalogRejectReason.TOO_LARGE) {
            verifier.verify(plain(payload(3, source = "[" + " ".repeat(SourceCatalogLimits.PAYLOAD) + "]")))
        }
        assertEquals(2, disk.writes)
    }

    @Test fun invalidCatalogNeverReachesSourceDecoder() {
        var calls = 0
        val rejecting = SourceCatalogVerifier { ++calls }
        reason(SourceCatalogRejectReason.MALFORMED) {
            rejecting.verify("""{"schema":2,"sources":[]}""".toByteArray())
        }
        assertEquals(0, calls)
    }

    @Test fun overlappingInstallsCannotDecreaseTheCommittedRevision() {
        val disk = FakeStorage()
        val store = SourceCatalogStore(disk, verifier)
        store.install(plain(payload(1)))
        val v2 = plain(payload(2))
        val v3 = plain(payload(3))
        val pool = java.util.concurrent.Executors.newFixedThreadPool(2)
        val start = java.util.concurrent.CountDownLatch(1)
        try {
            val two = pool.submit<SourceCatalogRejectReason?> {
                start.await()
                try { store.install(v2); null } catch (e: SourceCatalogRejected) { e.reason }
            }
            val three = pool.submit<Boolean> {
                start.await()
                store.install(v3).changed
            }
            start.countDown()
            val twoOutcome = two.get(5, java.util.concurrent.TimeUnit.SECONDS)
            assertTrue(twoOutcome == null || twoOutcome == SourceCatalogRejectReason.ROLLBACK)
            assertTrue(three.get(5, java.util.concurrent.TimeUnit.SECONDS))
            assertEquals(3, SourceCatalogStore(disk, verifier).current()?.revision)
        } finally {
            pool.shutdownNow()
        }
    }

    @Test fun equivalentDataAtSameRevisionStillRequiresIdenticalCatalogBytes() {
        val disk = FakeStorage()
        val store = SourceCatalogStore(disk, verifier)
        val p = payload(1)
        store.install(plain(p))
        reason(SourceCatalogRejectReason.EQUIVOCATION) { store.install(plain(p + "\n")) }
        assertEquals(1, disk.writes)
    }

    private fun payload(revision: Int, source: String = "[{\"id\":\"example\"}]") =
        """{"schema":1,"channel":"stable","revision":$revision,"minEngine":1,"maxEngine":1,"sources":$source}"""

    private fun plain(payload: String): ByteArray = payload.toByteArray()

    private fun reason(expected: SourceCatalogRejectReason, block: () -> Unit) {
        try {
            block()
            fail("Accepted an input expected to fail with $expected")
        } catch (e: SourceCatalogRejected) { assertEquals(expected, e.reason) }
    }

    private class FakeStorage : SourceCatalogStorage {
        var committed: ByteArray? = null
        var failAfterStaging = false
        var writes = 0
        override fun read() = committed?.copyOf()
        override fun replace(record: ByteArray) {
            val staged = record.copyOf()
            if (failAfterStaging) throw IOException("Stopped before commit")
            committed = staged
            writes++
        }
    }
}
