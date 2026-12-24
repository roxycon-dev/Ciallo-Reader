package com.example.source.sync

import java.io.IOException

/** Display-only calendar label. Numeric revision and payload digest remain authoritative. */
internal object SourceDisplayVersion {
    private val shape = Regex("[0-9]{4}\\.[0-9]{2}\\.[0-9]{2}\\.[0-9]{2}")
    const val MAX_SIDECAR_BYTES = 1024

    fun parse(value: String?): String? {
        if (value == null || !shape.matches(value)) return null
        val (year, month, day, sequence) = value.split('.').map(String::toInt)
        if (year !in 1..9999 || month !in 1..12 || sequence !in 1..99) return null
        val leap = year % 4 == 0 && (year % 100 != 0 || year % 400 == 0)
        val days = when (month) {
            2 -> if (leap) 29 else 28
            4, 6, 9, 11 -> 30
            else -> 31
        }
        return value.takeIf { day in 1..days }
    }
}

/** Optional, exact-digest-bound v5 presentation metadata. Cache and network failures cannot
 * make a valid source catalog installation fail or associate another revision's label with it. */
internal class RuntimeCatalogVersionMetadata(
    private val storage: SourceCatalogStorage,
    private val fetcher: SourceCatalogFetcher,
) {
    fun cached(catalog: VerifiedSourceCatalog<*>): String? {
        val bytes = try {
            storage.read()
        } catch (_: IOException) {
            null
        } catch (_: SecurityException) {
            null
        }
        return bytes?.let { verifiedRuntimeDisplayVersion(it, catalog.revision, catalog.payloadSha256Hex) }
    }

    fun refresh(catalog: VerifiedSourceCatalog<*>): String? {
        cached(catalog)?.let { return it }
        val bytes = try {
            fetcher.fetch()
        } catch (_: IOException) {
            return null
        } catch (_: SecurityException) {
            return null
        }
        val version = verifiedRuntimeDisplayVersion(bytes, catalog.revision, catalog.payloadSha256Hex)
            ?: return null
        try {
            storage.replace(bytes)
        } catch (_: IOException) {
            // The verified label is still valid for this in-memory snapshot.
        } catch (_: SecurityException) {
            // A display metadata write is not a rule install requirement.
        }
        return version
    }
}
