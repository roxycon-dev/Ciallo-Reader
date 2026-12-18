package com.example.source.sync

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.IOException
import java.io.InputStream
import java.security.MessageDigest

/**
 * App-private, crash-atomic single-record storage. Returning from [replace] means the
 * exact bytes are durable according to the platform atomic file's guarantees.
 */
interface SourceCatalogStorage {
    @Throws(IOException::class)
    fun read(): ByteArray?

    @Throws(IOException::class)
    fun replace(record: ByteArray)
}

data class SourceCatalogInstall<T>(
    val catalog: VerifiedSourceCatalog<T>,
    val changed: Boolean
)

/**
 * Construct once for each file; call from an IO dispatcher. Store does not own app source
 * preferences. Source definitions must pass complete validation before either local write.
 *
 * File stores high-water revision + payload digest, then previous and current envelopes.
 * Both are independently re-verified on cold start, never imported back as unsigned data.
 * A corrupt/incompatible current envelope can fall back to the last known good previous
 * envelope without lowering the revision that future network installs must exceed.
 */
class SourceCatalogStore<T>(
    private val storage: SourceCatalogStorage,
    private val verifier: SourceCatalogVerifier<T>
) {
    private val lock = Any()

    fun current(): VerifiedSourceCatalog<T>? = synchronized(lock) {
        val state = try {
            readState()
        } catch (_: SourceCatalogRejected) {
            // If the committed record is unreadable, retain the APK's built-in catalog.
            return@synchronized null
        } ?: return@synchronized null
        current(state) ?: previous(state)
    }

    fun install(envelope: ByteArray): SourceCatalogInstall<T> =
        checkNotNull(installIfRequested(envelope) { true })

    /**
     * User cancellation can be evaluated after verifying the candidate and immediately
     * before the first persistent write. Once that write starts, finish atomically.
     */
    fun installIfRequested(envelope: ByteArray, requested: () -> Boolean): SourceCatalogInstall<T>? =
        synchronized(lock) {
        if (!requested()) return@synchronized null
        // Verification and parsing are deliberately outside Android AtomicFile.startWrite().
        val candidate = verifier.verify(envelope)
        val state = readState()
        val nextDigest = candidate.payloadSha256Hex.hexToDigest()
        if (state != null) {
            if (candidate.revision < state.revision) reject(SourceCatalogRejectReason.ROLLBACK)
            if (candidate.revision == state.revision &&
                !MessageDigest.isEqual(nextDigest, state.payloadDigest)
            ) reject(SourceCatalogRejectReason.EQUIVOCATION)
            val existing = current(state)
            if (candidate.revision == state.revision && existing != null) {
                return@synchronized SourceCatalogInstall(existing, false).takeIf { requested() }
            }
            val fallback = (existing ?: previous(state))
                ?.takeIf { it.revision < candidate.revision }
            if (!writeState(candidate, nextDigest, fallback, requested)) return@synchronized null
        } else {
            if (!writeState(candidate, nextDigest, null, requested)) return@synchronized null
        }
        SourceCatalogInstall(candidate, true)
    }

    private fun current(state: State): VerifiedSourceCatalog<T>? =
        verifyCached(state.current)?.takeIf {
            it.revision == state.revision &&
                MessageDigest.isEqual(it.payloadSha256Hex.hexToDigest(), state.payloadDigest)
        }

    private fun previous(state: State): VerifiedSourceCatalog<T>? =
        verifyCached(state.previous)?.takeIf { it.revision < state.revision }

    private fun verifyCached(envelope: ByteArray?): VerifiedSourceCatalog<T>? = envelope?.let {
        try { verifier.verify(it) } catch (_: SourceCatalogRejected) { null }
    }

    private fun readState(): State? = storageCall {
        val record = storage.read() ?: return@storageCall null
        if (record.size > SourceCatalogLimits.STATE) reject(SourceCatalogRejectReason.STORAGE)
        DataInputStream(ByteArrayInputStream(record)).use { data ->
            if (data.readInt() != MAGIC) reject(SourceCatalogRejectReason.STORAGE)
            val revision = data.readInt()
            if (revision <= 0) reject(SourceCatalogRejectReason.STORAGE)
            val digest = ByteArray(32).also(data::readFully)
            val headerChecksum = ByteArray(32).also(data::readFully)
            if (!MessageDigest.isEqual(headerChecksum, checkedHeader(revision, digest))) {
                reject(SourceCatalogRejectReason.STORAGE)
            }
            // A meaningful previous frame is written first, so tail corruption is survivable.
            val previous = data.readFrame(missingAllowed = true)
            val current = try {
                data.readFrame().takeIf { data.read() == -1 }
            } catch (_: IOException) {
                null
            }
            State(revision, digest, current, previous)
        }
    }

    private fun writeState(
        candidate: VerifiedSourceCatalog<T>,
        digest: ByteArray,
        fallback: VerifiedSourceCatalog<T>?,
        requested: () -> Boolean
    ): Boolean = storageCall {
        val wire = ByteArrayOutputStream()
        DataOutputStream(wire).use { data ->
            data.writeInt(MAGIC)
            data.writeInt(candidate.revision)
            data.write(digest)
            data.write(checkedHeader(candidate.revision, digest))
            data.writeFrame(fallback?.envelope)
            data.writeFrame(candidate.envelope)
        }
        val bytes = wire.toByteArray()
        if (!requested()) return@storageCall false
        storage.replace(bytes)
        true
    }

    private inline fun <R> storageCall(doWork: () -> R): R = try {
        doWork()
    } catch (error: SourceCatalogRejected) {
        throw error
    } catch (_: IOException) {
        reject(SourceCatalogRejectReason.STORAGE)
    } catch (_: SecurityException) {
        reject(SourceCatalogRejectReason.STORAGE)
    }

    private data class State(
        val revision: Int,
        val payloadDigest: ByteArray,
        val current: ByteArray?,
        val previous: ByteArray?
    )

    private companion object {
        const val MAGIC = 0x43535231 // CSR1

        fun checkedHeader(revision: Int, digest: ByteArray): ByteArray {
            val tmp = ByteArrayOutputStream()
            DataOutputStream(tmp).use { header ->
                header.writeInt(MAGIC)
                header.writeInt(revision)
                header.write(digest)
            }
            return sha256(tmp.toByteArray())
        }

        fun DataInputStream.readFrame(missingAllowed: Boolean = false): ByteArray? {
            val count = readInt()
            if (missingAllowed && count == 0) return null
            if (count !in 1..SourceCatalogLimits.ENVELOPE || count > available()) {
                throw IOException("Invalid catalog frame length")
            }
            return ByteArray(count).also(::readFully)
        }

        fun DataOutputStream.writeFrame(bytes: ByteArray?) {
            writeInt(bytes?.size ?: 0)
            if (bytes != null) write(bytes)
        }
    }
}

private fun String.hexToDigest(): ByteArray {
    check(length == 64)
    return ByteArray(32) { i ->
        val high = this[i * 2].digitToInt(16)
        val low = this[i * 2 + 1].digitToInt(16)
        ((high shl 4) or low).toByte()
    }
}

internal fun InputStream.readCatalogBounded(limit: Int): ByteArray {
    val result = ByteArrayOutputStream(minOf(limit, 8192))
    val chunk = ByteArray(8192)
    var total = 0
    while (true) {
        // Read at most one byte beyond the bound to distinguish exact-size input from oversize.
        val count = read(chunk, 0, minOf(chunk.size, limit - total + 1))
        if (count < 0) break
        if (count == 0) {
            val single = read()
            if (single < 0) break
            if (total == limit) reject(SourceCatalogRejectReason.TOO_LARGE)
            result.write(single)
            total++
            continue
        }
        total += count
        if (total > limit) reject(SourceCatalogRejectReason.TOO_LARGE)
        result.write(chunk, 0, count)
    }
    return result.toByteArray()
}
