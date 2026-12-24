package com.example.source.sync

import java.io.IOException
import org.junit.Assert.*
import org.junit.Test

class SourceDisplayVersionTest {
    private val verifier = SourceCatalogVerifier { it }
    private fun catalog(revision: Int, trailer: String = "") = verifier.verify(
        ("""{"schema":1,"channel":"stable","revision":$revision,"minEngine":1,"maxEngine":1,"sources":[]}""" + trailer).toByteArray(),
    )

    private fun sidecar(revision: Int, digest: String, label: String = "2026.12.24.01") =
        """{"schema":"ciallo-source-version/v1","revision":$revision,"displayVersion":"$label","sha256":"$digest"}"""

    @Test fun validatesAsciiGregorianDatesAndSequence() {
        for (value in listOf("2026.12.24.01", "2000.02.29.99", "0001.01.01.01", "9999.12.31.99"))
            assertEquals(value, SourceDisplayVersion.parse(value))
        for (value in listOf(null, "2026.02.29.01", "1900.02.29.01", "2026.04.31.01", "2026.12.24.00",
            "2026.12.24.100", "2026.00.01.01", "2026.12.00.01", "0000.01.01.01", "２０２６.12.24.01",
            "2026.1.01.01", "2026.12.24.01 "))
            assertNull(value, SourceDisplayVersion.parse(value))
    }

    @Test fun sidecarRequiresExactShapeAndInstalledIdentity() {
        val catalog = catalog(7)
        val digest = catalog.payloadSha256Hex
        val wire = sidecar(7, digest)
        fun verify(json: String, expected: VerifiedSourceCatalog<String> = catalog) =
            verifiedRuntimeDisplayVersion(json.toByteArray(), expected.revision, expected.payloadSha256Hex)
        assertEquals("2026.12.24.01", verify(wire))
        assertNull(verify(wire, catalog(8)))
        assertNull(verify(wire, catalog(7, "\n")))
        assertNull(verify(wire.replace("\"revision\":7", "\"revision\":\"7\"")))
        assertNull(verify(wire.replace("\"revision\":7", "\"revision\":7,\"revision\":7")))
        assertNull(verify(wire.replace("\"revision\":7", "\"revision\":7,\"extra\":0")))
        assertNull(verify(wire.replace("2026.12.24.01", "2026.12.24.00")))
        assertNull(verify(wire.replace(digest, digest.uppercase())))
        assertNull(verify(wire + " ".repeat(1024)))
    }

    @Test fun offlineCacheAndFailedFetchCannotMislabelRuleRevision() {
        val installed = catalog(7)
        val next = catalog(8)
        var data: ByteArray? = null
        var incoming = sidecar(7, installed.payloadSha256Hex).toByteArray()
        var failNetwork = false
        var requests = 0
        val storage = object : SourceCatalogStorage {
            override fun read() = data
            override fun replace(record: ByteArray) { data = record.copyOf() }
        }
        val cache = RuntimeCatalogVersionMetadata(storage, SourceCatalogFetcher {
            requests++
            if (failNetwork) throw IOException("offline")
            incoming
        })
        assertNull(cache.cached(installed))
        assertEquals(0, requests)
        assertEquals("2026.12.24.01", cache.refresh(installed))
        assertEquals("2026.12.24.01", cache.cached(installed))
        assertEquals(1, requests)
        assertNull(cache.cached(next))
        failNetwork = true
        assertNull(cache.refresh(next))
        assertEquals("2026.12.24.01", cache.cached(installed))
        failNetwork = false
        incoming = sidecar(8, next.payloadSha256Hex, "2026.12.24.02").toByteArray()
        assertEquals("2026.12.24.02", cache.refresh(next))
        assertEquals("2026.12.24.02", cache.cached(next))
    }
}
