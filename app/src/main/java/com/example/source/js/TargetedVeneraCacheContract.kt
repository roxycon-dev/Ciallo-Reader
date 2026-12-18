package com.example.source.js

import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction
import java.security.MessageDigest

internal enum class TargetedVeneraCacheStatus { NOT_LEGACY_ID, NO_APPROVED_PIN, PIN_APPROVED }

/** An APK-approved artifact pin; not derivable from index-version metadata or supplied by the UI. */
internal data class TargetedVeneraPin(
    val sourceId: String,
    val key: String,
    val upstreamCommit: String,
    val upstreamFileName: String,
    val explicitAstVersion: String,
    val upstreamRawSha256: String,
)

/** A caller-supplied receipt plus raw bytes. This layer performs no fetching. */
internal data class TargetedVeneraCandidate(val commit: String, val fileName: String, val raw: ByteArray)

internal enum class TargetedVeneraOutcome {
    NOT_EXPLICIT, NOT_REFERENCED, NO_APPROVED_PIN, NO_LOCAL_SOURCE, NO_ARTIFACT, PIN_MISMATCH,
    STATIC_IDENTITY_MISMATCH, STALE_CACHE, UNCHANGED, COMMITTED, CACHE_FAILURE, CACHE_COMMIT_UNCERTAIN,
}

/** A write attempt was made, but its committed state could not be positively confirmed. Read before retrying. */
internal class TargetedVeneraCacheCommitUncertain(cause: Exception) : java.io.IOException("Unconfirmed targeted index commit", cause)

internal data class TargetedVeneraCacheResult(
    val outcome: TargetedVeneraOutcome,
    val sourceId: String? = null,
    val installedVersion: String? = null,
)

/** Pure verification and a narrow compare/commit contract. Android gives it an AtomicFile-backed port. */
internal object TargetedVeneraCacheContract {
    private val digestPattern = Regex("[0-9a-f]{64}")
    private val commitPattern = Regex("[0-9a-f]{40}")
    private val keyPattern = Regex("[a-z0-9][a-z0-9_]{0,59}")
    private val namePattern = Regex("[A-Za-z0-9_-][A-Za-z0-9_.-]{0,156}\\.js")

    data class StaticIdentity(val key: String, val explicitVersion: String, val hasSearch: Boolean)
    data class IndexSnapshot(
        val generation: String,
        val selectedRowFingerprint: String?,
        val records: List<ManualVeneraRefreshPlan.Installed>,
    )

    interface CachePort {
        /** The caller holds the index/cache writer lock for the entire publish call. */
        fun current(): IndexSnapshot?
        fun stageBlob(filename: String, sha256: String, bytes: ByteArray)
        fun commitOne(generation: String, old: ManualVeneraRefreshPlan.Installed, next: ManualVeneraRefreshPlan.Installed)
    }

    class PinnedRaw internal constructor(val pin: TargetedVeneraPin, val text: String, raw: ByteArray) {
        private val rawBytes = raw.copyOf()
        internal fun isolatedBytes(): ByteArray = rawBytes.copyOf()
    }
    private data class Prepared(
        val sourceId: String, val artifact: ManualVeneraRefreshPlan.ValidatedArtifact, val blob: ByteArray,
    )

    fun sha256(bytes: ByteArray): String = MessageDigest.getInstance("SHA-256").digest(bytes)
        .joinToString("") { (it.toInt() and 255).toString(16).padStart(2, '0') }

    fun verifyRaw(pin: TargetedVeneraPin, candidate: TargetedVeneraCandidate, maxBytes: Int): PinnedRaw? {
        if (!keyPattern.matches(pin.key) || pin.sourceId != "js_${pin.key}" || !commitPattern.matches(pin.upstreamCommit) ||
            !namePattern.matches(pin.upstreamFileName) || ".." in pin.upstreamFileName ||
            !digestPattern.matches(pin.upstreamRawSha256) || !validVersion(pin.explicitAstVersion) ||
            candidate.commit != pin.upstreamCommit || candidate.fileName != pin.upstreamFileName || candidate.raw.size !in 1..maxBytes
        ) return null
        val raw = candidate.raw.copyOf()
        if (sha256(raw) != pin.upstreamRawSha256) return null
        val text = try {
            Charsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(raw)).toString()
        } catch (_: java.nio.charset.CharacterCodingException) { return null }
        return PinnedRaw(pin, text, raw)
    }

    /** Immutable snapshot of the one requested cache entry and the bytes read for it. */
    data class ReloadSnapshot<T>(
        val key: String,
        val version: String,
        val filename: String,
        val body: String,
        val row: T,
    )

    fun <T, R : Any> loadConfirmedSnapshot(
        pin: TargetedVeneraPin,
        rawCachePrefix: String,
        activePin: () -> TargetedVeneraPin?,
        readSelected: (String) -> ReloadSnapshot<T>?,
        construct: (ReloadSnapshot<T>) -> R?,
    ): R? {
        if (activePin() != pin) return null
        val snapshot = readSelected(pin.key) ?: return null
        if (!matchesInstalledArtifact(pin, snapshot.key, snapshot.version, snapshot.filename, snapshot.body, rawCachePrefix) ||
            activePin() != pin
        ) return null
        // Hand off this snapshot, not a path to reopen after validation.
        return construct(snapshot)?.takeIf { activePin() == pin }
    }

    /** Check the loaded runtime bytes, not the version label or the availability of a catalog pin. */
    fun matchesInstalledArtifact(
        pin: TargetedVeneraPin,
        declaredKey: String,
        installedVersion: String,
        storedFilename: String,
        storedBody: String,
        rawCachePrefix: String,
    ): Boolean {
        if (pin.sourceId != "js_${pin.key}" || declaredKey != pin.key ||
            installedVersion != pin.explicitAstVersion || !digestPattern.matches(pin.upstreamRawSha256) ||
            rawCachePrefix.isEmpty() || !storedBody.startsWith(rawCachePrefix)
        ) return false
        val stored = storedBody.toByteArray(Charsets.UTF_8)
        if (storedFilename != "venera_${sha256(stored)}.js") return false
        val prefixSize = rawCachePrefix.toByteArray(Charsets.UTF_8).size
        return stored.size > prefixSize && sha256(stored.copyOfRange(prefixSize, stored.size)) == pin.upstreamRawSha256
    }

    fun hasOneOwnedSelection(snapshot: IndexSnapshot, sourceId: String): Boolean =
        snapshot.records.filter { it.sourceId == sourceId }.singleOrNull()?.owner == ManualVeneraRefreshPlan.Owner.LEGACY_VENERA

    fun publish(
        baseline: IndexSnapshot,
        raw: PinnedRaw,
        rawIdentity: StaticIdentity?,
        patchedIdentity: StaticIdentity?,
        rawCachePrefix: String,
        maxBlobBytes: Int,
        cache: CachePort,
    ): TargetedVeneraCacheResult {
        val pin = raw.pin
        fun result(outcome: TargetedVeneraOutcome) = TargetedVeneraCacheResult(outcome)
        val prepared = prepare(raw, rawIdentity, patchedIdentity, rawCachePrefix, maxBlobBytes)
            ?: return result(TargetedVeneraOutcome.STATIC_IDENTITY_MISMATCH)
        val current = cache.current() ?: return result(TargetedVeneraOutcome.STALE_CACHE)
        val oldSelected = baseline.records.filter { it.sourceId == pin.sourceId }.singleOrNull()
        val currentSelected = current.records.filter { it.sourceId == pin.sourceId }.singleOrNull()
        if (oldSelected == null || oldSelected.owner != ManualVeneraRefreshPlan.Owner.LEGACY_VENERA ||
            oldSelected != currentSelected || baseline.selectedRowFingerprint == null ||
            baseline.selectedRowFingerprint != current.selectedRowFingerprint
        ) return result(TargetedVeneraOutcome.STALE_CACHE)
        val decision = ManualVeneraRefreshPlan.decide(ManualVeneraRefreshPlan.Intent.EXPLICIT_SOURCE_SELECTION,
            prepared.sourceId, pin.key, current.records, setOf(prepared.sourceId), prepared.artifact)
        if (decision !is ManualVeneraRefreshPlan.Decision.Replace) {
            return result(when ((decision as ManualVeneraRefreshPlan.Decision.Keep).reason) {
                ManualVeneraRefreshPlan.KeptBecause.IDENTICAL_ARTIFACT -> TargetedVeneraOutcome.UNCHANGED
                ManualVeneraRefreshPlan.KeptBecause.IDENTICAL_BYTES_VERSION_CONFLICT -> TargetedVeneraOutcome.STATIC_IDENTITY_MISMATCH
                else -> TargetedVeneraOutcome.NO_LOCAL_SOURCE
            })
        }
        cache.stageBlob(decision.next.filename, requireNotNull(decision.next.storedSha256), prepared.blob)
        cache.commitOne(current.generation, decision.expected, decision.next)
        return TargetedVeneraCacheResult(TargetedVeneraOutcome.COMMITTED, prepared.sourceId, decision.next.version)
    }

    private fun prepare(
        raw: PinnedRaw,
        rawIdentity: StaticIdentity?,
        patchedIdentity: StaticIdentity?,
        prefix: String,
        maxBlobBytes: Int,
    ): Prepared? {
        val pin = raw.pin
        val expected = StaticIdentity(pin.key, pin.explicitAstVersion, true)
        if (rawIdentity != expected || patchedIdentity != expected) return null
        val prefixBytes = prefix.toByteArray(Charsets.UTF_8)
        val bytes = raw.isolatedBytes()
        if (sha256(bytes) != pin.upstreamRawSha256) return null
        val blob = prefixBytes + bytes
        if (blob.size !in 1..maxBlobBytes) return null
        val sha = sha256(blob)
        return Prepared(pin.sourceId, ManualVeneraRefreshPlan.ValidatedArtifact(pin.key,
            pin.explicitAstVersion, true, "venera_$sha.js", sha), blob)
    }

    private fun validVersion(value: String) = value.length in 1..64 && value.isNotBlank() &&
        value == value.trim() && value.none(Char::isISOControl)
}
