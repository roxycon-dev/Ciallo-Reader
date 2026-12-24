package com.example.source.sync

/** Latest UI-visible check status; failed checks never clear installed catalog metadata. */
data class SourceCatalogSyncUiState(
    val phase: SourceCatalogSyncPhase = SourceCatalogSyncPhase.Idle,
    val revision: Int? = null,
    val lastCheckedAtMillis: Long? = null,
    val managedSourceCount: Int? = null,
    val failure: SourceCatalogSyncFailure? = null,
    val appliedRuleCount: Int? = null,
    val repositorySourceCount: Int? = null,
    val displayVersion: String? = null,
    val runtimeRevision: Int? = null,
    val runtimeDisplayVersion: String? = null,
)

enum class SourceCatalogSyncPhase { Idle, Checking, UpToDate, Updated, Failed }

enum class SourceCatalogSyncFailure { Offline, Timeout, Unavailable, InvalidCatalog, IncompatibleCatalog, Storage }
