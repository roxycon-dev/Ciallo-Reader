package com.example.source.sync

import java.io.ByteArrayInputStream
import java.io.IOException
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.Signature
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi
import org.junit.Assert.*
import org.junit.Test

@OptIn(ExperimentalEncodingApi::class)
class SourceCatalogSecurityTest {
    private val verifier = SourceCatalogVerifier(mapOf(KEY to PAIR.public)) { sources: String ->
        check(sources.startsWith("[") && "forbidden" !in sources)
        sources
    }

    @Test fun signedBytesAndDigestAreExact() {
        val payload = payload(1)
        val verified = verifier.verify(signed(payload))
        assertEquals(1, verified.revision)
        assertEquals("[{\"id\":\"example\"}]", verified.sources)
        assertEquals(sha256(payload.toByteArray()).hexLower(), verified.payloadSha256Hex)
        reason(SourceCatalogRejectReason.BAD_SIGNATURE) {
            verifier.verify(signed(payload, signPayload = payload + "\n"))
        }
        reason(SourceCatalogRejectReason.BAD_SIGNATURE) {
            verifier.verify(signed(payload, domain = "OTHER\n"))
        }
    }

    @Test fun rejectsUnknownSignerAndNoncanonicalRepresentations() {
        reason(SourceCatalogRejectReason.UNTRUSTED_KEY) {
            verifier.verify(signed(payload(1), keyId = "foreign"))
        }
        val requiresPadding = payload(1).let { if (it.length % 3 == 0) "$it " else it }
        reason(SourceCatalogRejectReason.MALFORMED) {
            verifier.verify(signed(requiresPadding, b64 = { it.trimEnd('=') }))
        }
        reason(SourceCatalogRejectReason.MALFORMED) {
            verifier.verify(signed(payload(1), b64 = { "+ " + it }))
        }
    }

    @Test fun exactJsonShapeAndScalarEncodingFailClosed() {
        val wire = signed(payload(1)).toString(Charsets.UTF_8)
        for (bad in listOf(
            wire.replace("\"format\":1", "\"format\":1,\"\\u0066ormat\":1"),
            wire.replace("\"format\":1", "\"format\":1.0"),
            wire.replace("\"format\":1", "\"format\":01"),
            wire.replace("\"format\":1", "\"format\":1,\"different\":null"),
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
        )) reason(SourceCatalogRejectReason.MALFORMED) { verifier.verify(signed(badPayload)) }
    }

    @Test fun schemaAndCompatibilityCheckPrecedeInstallation() {
        val disk = FakeStorage()
        val store = SourceCatalogStore(disk, verifier)
        store.install(signed(payload(1)))
        reason(SourceCatalogRejectReason.INCOMPATIBLE) {
            store.install(signed(payload(2).replace("\"minEngine\":1,\"maxEngine\":1", "\"minEngine\":2,\"maxEngine\":2")))
        }
        reason(SourceCatalogRejectReason.INVALID_SOURCES) {
            store.install(signed(payload(2, source = "[\"forbidden\"]")))
        }
        assertEquals(1, disk.writes)
        assertEquals(1, store.current()?.revision)
    }

    @Test fun failedAtomicReplaceDoesNotLoseCurrentAndReopeningRejectsReplay() {
        val disk = FakeStorage()
        val store = SourceCatalogStore(disk, verifier)
        val v1 = signed(payload(1))
        val v2 = signed(payload(2))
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
            restart.install(signed(payload(2, source = "[{\"id\":\"different\"}]")))
        }
        assertEquals(2, disk.writes)
    }

    @Test fun tornCurrentRecoversPreviousButCannotLowerRememberedRevision() {
        val disk = FakeStorage()
        val store = SourceCatalogStore(disk, verifier)
        val v4 = signed(payload(4))
        val v5 = signed(payload(5))
        store.install(v4)
        store.install(v5)
        disk.committed = checkNotNull(disk.committed).dropLast(12).toByteArray()
        val reopening = SourceCatalogStore(disk, verifier)
        assertEquals(4, reopening.current()?.revision)
        reason(SourceCatalogRejectReason.ROLLBACK) { reopening.install(v4) }
        reason(SourceCatalogRejectReason.EQUIVOCATION) {
            reopening.install(signed(payload(5, source = "[]")))
        }
        assertTrue(reopening.install(v5).changed)
        assertEquals(5, reopening.current()?.revision)
    }

    @Test fun corruptEnvelopeFallsBackAndOversizedReadsNeverRetainNewData() {
        val disk = FakeStorage()
        val store = SourceCatalogStore(disk, verifier)
        store.install(signed(payload(1)))
        store.install(signed(payload(2)))
        disk.committed = checkNotNull(disk.committed).copyOf().also { it[it.size - 5] = 0 }
        assertEquals(1, SourceCatalogStore(disk, verifier).current()?.revision)
        reason(SourceCatalogRejectReason.TOO_LARGE) {
            store.install(ByteArray(SourceCatalogLimits.ENVELOPE + 1))
        }
        reason(SourceCatalogRejectReason.TOO_LARGE) {
            ByteArrayInputStream(ByteArray(129)).readCatalogBounded(128)
        }
        assertEquals(128, ByteArrayInputStream(ByteArray(128)).readCatalogBounded(128).size)
        reason(SourceCatalogRejectReason.TOO_LARGE) {
            verifier.verify(signed(payload(3, source = "[" + " ".repeat(SourceCatalogLimits.PAYLOAD) + "]")))
        }
        assertEquals(2, disk.writes)
    }

    @Test fun validatorDoesNotExposeUnsignedDataToCallback() {
        var calls = 0
        val rejecting = SourceCatalogVerifier(mapOf(KEY to PAIR.public)) { ++calls }
        reason(SourceCatalogRejectReason.BAD_SIGNATURE) {
            rejecting.verify(signed(payload(1), signPayload = payload(2)))
        }
        assertEquals(0, calls)
    }


    @Test fun overlappingInstallsCannotDecreaseTheCommittedRevision() {
        val disk = FakeStorage()
        val store = SourceCatalogStore(disk, verifier)
        store.install(signed(payload(1)))
        val v2 = signed(payload(2))
        val v3 = signed(payload(3))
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

    @Test fun equivalentDataAtSameRevisionStillRequiresIdenticalSignedBytes() {
        val disk = FakeStorage()
        val store = SourceCatalogStore(disk, verifier)
        val p = payload(1)
        store.install(signed(p))
        reason(SourceCatalogRejectReason.EQUIVOCATION) { store.install(signed(p + "\n")) }
        assertEquals(1, disk.writes)
    }

    private fun payload(revision: Int, source: String = "[{\"id\":\"example\"}]") =
        """{"schema":1,"channel":"stable","revision":$revision,"minEngine":1,"maxEngine":1,"sources":$source}"""

    private fun signed(
        payload: String,
        signPayload: String = payload,
        keyId: String = KEY,
        domain: String = "CIALLO-SOURCES-V1\n",
        b64: (String) -> String = { it }
    ): ByteArray {
        val signature = Signature.getInstance("SHA256withRSA").run {
            initSign(PAIR.private)
            update(domain.toByteArray(Charsets.US_ASCII))
            update(signPayload.toByteArray())
            sign()
        }
        val p = b64(Base64.Default.encode(payload.toByteArray()))
        val s = Base64.Default.encode(signature)
        return """{"format":1,"keyId":"$keyId","payload":"$p","signature":"$s"}""".toByteArray()
    }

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

    private companion object {
        const val KEY = "stable-rsa-2026-01"
        val PAIR: KeyPair = KeyPairGenerator.getInstance("RSA").run { initialize(3072); generateKeyPair() }
    }
}
