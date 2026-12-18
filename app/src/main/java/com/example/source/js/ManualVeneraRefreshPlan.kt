package com.example.source.js

/** A pure, proposal-only model for a separately user-initiated legacy update. No download or writes. */
internal object ManualVeneraRefreshPlan {
    /** Production would set EXPLICIT_SOURCE_SELECTION only at the user's single-source action. */
    enum class Intent { EXPLICIT_SOURCE_SELECTION, BACKGROUND, OFFICIAL_CATALOG }
    enum class Owner { LEGACY_VENERA, APK, LOCAL_IMPORT, OTHER_LOCAL }
    enum class Compatibility { STATIC_ONLY_SAVED_IDS_UNVERIFIED }
    enum class KeptBecause {
        NOT_EXPLICIT, NOT_MANAGED_LEGACY_ID, INDEX_KEY_MISMATCH, LOCAL_SELECTION_ABSENT,
        LOCAL_SELECTION_AMBIGUOUS, NOT_LEGACY_OWNED, NO_VALIDATED_ARTIFACT, DECLARED_KEY_MISMATCH,
        INVALID_STATIC_METADATA, IDENTICAL_BYTES_VERSION_CONFLICT, IDENTICAL_ARTIFACT,
    }

    /** Installed data only. This model does not own enable flags, accounts, order, or shelf references. */
    data class Installed(
        val sourceId: String,
        val owner: Owner,
        val version: String,
        val filename: String,
        val storedSha256: String? = null,
    )

    /** Descriptor supplied after static validation; this type does not claim its own attestation. */
    data class ValidatedArtifact(
        val declaredKey: String,
        val staticVersion: String,
        val hasSearchDeclaration: Boolean,
        val stagedFilename: String,
        val stagedBlobSha256: String,
    )

    sealed interface Decision {
        data class Keep(val reason: KeptBecause) : Decision

        /** The expected local row acts as a compare-and-swap precondition for the preview reduction. */
        sealed interface Replace : Decision {
            val expected: Installed
            val next: Installed
            val compatibility: Compatibility get() = Compatibility.STATIC_ONLY_SAVED_IDS_UNVERIFIED
        }
    }

    private data class Proposed(override val expected: Installed, override val next: Installed) : Decision.Replace

    enum class PreviewState { UNCHANGED, STALE_SELECTION, REPLACED }
    data class Preview(val state: PreviewState, val records: List<Installed>)

    private val stableId = Regex("js_[a-z0-9][a-z0-9_]{0,59}")
    private val contentDigest = Regex("[0-9a-f]{64}")

    /** [officialLegacyIds] must be the APK's frozen legacy allowlist, never a value from either repository. */
    fun decide(
        intent: Intent,
        selectedSourceId: String,
        indexKey: String?,
        installed: List<Installed>,
        officialLegacyIds: Set<String>,
        artifact: ValidatedArtifact?,
    ): Decision {
        fun keep(reason: KeptBecause) = Decision.Keep(reason)
        if (intent != Intent.EXPLICIT_SOURCE_SELECTION) return keep(KeptBecause.NOT_EXPLICIT)
        if (!stableId.matches(selectedSourceId) || selectedSourceId !in officialLegacyIds) {
            return keep(KeptBecause.NOT_MANAGED_LEGACY_ID)
        }
        val selectedKey = selectedSourceId.removePrefix("js_")
        if (indexKey != selectedKey) return keep(KeptBecause.INDEX_KEY_MISMATCH)

        val matching = installed.filter { it.sourceId == selectedSourceId }
        if (matching.isEmpty()) return keep(KeptBecause.LOCAL_SELECTION_ABSENT)
        if (matching.size != 1) return keep(KeptBecause.LOCAL_SELECTION_AMBIGUOUS)
        val current = matching.single()
        if (current.owner != Owner.LEGACY_VENERA) return keep(KeptBecause.NOT_LEGACY_OWNED)
        artifact ?: return keep(KeptBecause.NO_VALIDATED_ARTIFACT)
        if (artifact.declaredKey != selectedKey) return keep(KeptBecause.DECLARED_KEY_MISMATCH)
        val digest = artifact.stagedBlobSha256
        if (!artifact.hasSearchDeclaration || !contentDigest.matches(digest) ||
            artifact.stagedFilename != "venera_$digest.js" ||
            artifact.staticVersion.length !in 1..64 || artifact.staticVersion.isBlank() ||
            artifact.staticVersion != artifact.staticVersion.trim() || artifact.staticVersion.any(Char::isISOControl)
        ) return keep(KeptBecause.INVALID_STATIC_METADATA)

        // Opaque script versions are not app/runtime versions or a safe semver ordering signal.
        // The known staged bytes are the artifact identity; index-advertised versions are not inputs.
        if (current.storedSha256 == digest) {
            return keep(if (current.version == artifact.staticVersion) KeptBecause.IDENTICAL_ARTIFACT
                else KeptBecause.IDENTICAL_BYTES_VERSION_CONFLICT)
        }
        return Proposed(current, current.copy(version = artifact.staticVersion,
            filename = artifact.stagedFilename, storedSha256 = digest))
    }

    /** Pure CAS preview: retain unrelated rows, including concurrent changes and extra local definitions. */
    fun preview(installedNow: List<Installed>, decision: Decision): Preview {
        if (decision !is Decision.Replace) return Preview(PreviewState.UNCHANGED, installedNow)
        val expected = decision.expected
        val next = decision.next
        if (next.sourceId != expected.sourceId || next.owner != Owner.LEGACY_VENERA ||
            expected.owner != Owner.LEGACY_VENERA
        ) return Preview(PreviewState.STALE_SELECTION, installedNow)
        val matching = installedNow.indices.filter { installedNow[it].sourceId == expected.sourceId }
        if (matching.size != 1 || installedNow[matching.single()] != expected) {
            return Preview(PreviewState.STALE_SELECTION, installedNow)
        }
        val index = matching.single()
        val records = installedNow.toMutableList().apply { this[index] = next }.toList()
        return Preview(PreviewState.REPLACED, records)
    }
}
