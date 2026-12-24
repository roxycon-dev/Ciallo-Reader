package com.example.source.sync

import android.content.Context
import com.example.source.BookSource
import com.example.source.js.JsComicSource
import com.example.source.js.JsSourceKind
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

internal object UnifiedSourceRepoRegistry {
    private val mutableUpdates = MutableStateFlow<UnifiedRepoSnapshot?>(null)
    val updates = mutableUpdates.asStateFlow()

    fun current(): UnifiedRepoSnapshot? = mutableUpdates.value

    fun currentSource(id: String): BookSource? =
        mutableUpdates.value?.activeSources?.firstOrNull { it.id == id }

    fun install(snapshot: UnifiedRepoSnapshot?) {
        mutableUpdates.value = snapshot
    }

    fun clear() {
        mutableUpdates.value = null
    }
}

internal object UnifiedSourceMaterializer {
    fun buildSnapshot(
        context: Context,
        verified: VerifiedUnifiedRepo,
    ): UnifiedRepoSnapshot {
        val appContext = context.applicationContext
        val activeSources = mutableListOf<BookSource>()
        val pausedIds = LinkedHashSet<String>()
        val removedIds = LinkedHashSet<String>()
        val wholeBookNovelIds = LinkedHashSet<String>()

        for (entry in verified.manifest.sources) {
            if (entry.status == UnifiedSourceStatus.REMOVED) {
                removedIds.add(entry.id)
                continue
            }
            if (entry.status == UnifiedSourceStatus.PAUSED) {
                pausedIds.add(entry.id)
            }
            if (entry.kind == JsSourceKind.NOVEL && entry.supportsWholeBookEpub &&
                entry.status == UnifiedSourceStatus.ACTIVE
            ) {
                wholeBookNovelIds.add(entry.id)
            }
            if (entry.runtime == UnifiedSourceRuntime.JS) {
                val sha = entry.sha256 ?: continue
                val script = verified.scriptsBySha[sha] ?: continue
                val key = entry.id.removePrefix("js_")
                activeSources += JsComicSource(
                    context = appContext,
                    sourceKey = key,
                    name = entry.name,
                    version = entry.version,
                    script = script,
                    insecureTls = entry.insecureTls,
                    loginRequired = entry.loginRequired,
                    importedSearch = entry.supportsSearch,
                    explicitId = entry.id,
                    sourceKind = entry.kind,
                    supportsWholeBookEpub = entry.supportsWholeBookEpub,
                    supportsChapterInlineArtwork = entry.supportsInlineArtwork,
                    repoManaged = true,
                    repoScriptDigest = sha,
                    supportDownloadOverride = entry.supportsDownload,
                )
            }
        }
        return UnifiedRepoSnapshot(
            revision = verified.manifest.revision,
            activeSources = activeSources,
            pausedIds = pausedIds,
            removedIds = removedIds,
            wholeBookNovelIds = wholeBookNovelIds,
            totalEntries = verified.manifest.sources.size,
            directRoutes = verified.directRoutes,
            displayVersion = verified.manifest.displayVersion,
        )
    }
}
