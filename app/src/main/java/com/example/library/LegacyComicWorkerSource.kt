package com.example.library

import com.example.source.ComicSource
import com.example.source.SourceManager
import com.example.source.impl.ManagedComickSource
import com.example.source.js.JsComicSource
import com.example.source.sync.ManagedSourceCatalog
import com.example.source.sync.ManagedSourceCatalogDecoder

internal sealed interface ComicDownloadSourceResolution {
    data class Available(val source: ComicSource) : ComicDownloadSourceResolution
    data class PolicyHeld(val reason: HoldReason) : ComicDownloadSourceResolution
    data object Missing : ComicDownloadSourceResolution

    enum class HoldReason { USER_DISABLED, OFFICIAL_PAUSED }

    companion object {
        fun from(source: ComicSource?): ComicDownloadSourceResolution =
            if (source == null) Missing else Available(source)
    }
}

/** Existing ComicK caller/test identity; it uses the same worker policy as the other fixed IDs. */
internal suspend fun resolveComickWorkerSource(
    preferences: SourceManager,
    installed: ManagedSourceCatalog?,
    cached: ComicSource?,
    legacy: suspend () -> ComicSource?,
): ComicSource? = (resolveLegacyComicWorkerSource(
    ManagedComickSource.SOURCE_ID, preferences, installed, cached, legacy,
) as? ComicDownloadSourceResolution.Available)?.source

/** Resolve only an existing local provider; never write preferences or restart work here. */
internal suspend fun resolveLegacyComicWorkerSource(
    id: String,
    preferences: SourceManager,
    installed: ManagedSourceCatalog?,
    cached: ComicSource?,
    legacy: suspend () -> ComicSource?,
): ComicDownloadSourceResolution {
    if (id !in ManagedSourceCatalogDecoder.legacyComicSourceIds) return ComicDownloadSourceResolution.Missing
    if (!preferences.isSourceEnabled(id)) return ComicDownloadSourceResolution.PolicyHeld(
        ComicDownloadSourceResolution.HoldReason.USER_DISABLED,
    )
    // A user definition owns the ID even if it cannot download comic chapters.
    if (preferences.isCustomSource(id)) return ComicDownloadSourceResolution.from(preferences.getSource(id) as? ComicSource)
    val comick = id == ManagedComickSource.SOURCE_ID
    val sameIdCache = cached?.takeIf { it.id == id && it !is ManagedComickSource }
    val provenLocal = sameIdCache?.takeIf {
        // ComicK already lets an APK/local override win. Do not extend this assumption
        // to other source types: their cache must explicitly identify itself as a user import.
        (it as? JsComicSource)?.isUserImported ?: comick
    }
    if (provenLocal != null) return ComicDownloadSourceResolution.Available(provenLocal)
    if (installed?.pausedSourceIds?.contains(id) == true) return ComicDownloadSourceResolution.PolicyHeld(
        ComicDownloadSourceResolution.HoldReason.OFFICIAL_PAUSED,
    )
    if (comick) installed?.comickReplacement?.let { return ComicDownloadSourceResolution.Available(it) }
    return ComicDownloadSourceResolution.from(sameIdCache ?: legacy()?.takeIf { it.id == id && it !is ManagedComickSource })
}

/** Mutate neither completed work nor an already paused/failed task. No queue action is implied. */
internal fun ComicDownloadTask.pausedBySourcePolicy(): ComicDownloadTask? =
    takeIf { it.status == ComicDownloadStatus.DOWNLOADING }?.copy(status = ComicDownloadStatus.PAUSED)
