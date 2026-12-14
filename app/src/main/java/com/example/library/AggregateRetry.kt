package com.example.library

import com.example.source.BookSource
import com.example.source.isComicSource
import com.example.source.isNovelSource
import kotlinx.coroutines.CancellationException

internal fun LibraryUiState.AggregateGroup.canRetry() =
    !loading && books.isEmpty() && (failure != null || !error.isNullOrBlank())

internal fun BookSource.canRetryAggregate(kind: String) =
    capabilities.supportSearch && !capabilities.environmentOnly && when (kind) {
        "novel" -> isNovelSource
        "comic" -> isComicSource
        else -> false
    }

/** Retry is in place: first-hit promotion belongs to the initial search, not a user's selected group. */
internal fun LibraryUiState.AggregateResults.replaceRetryGroup(group: LibraryUiState.AggregateGroup): LibraryUiState.AggregateResults {
    val updated = groups.map { if (it.sourceId == group.sourceId) group else it }
    return copy(groups = updated, running = updated.any { it.loading })
}

internal suspend fun retryAggregateGroup(
    source: BookSource,
    keyword: String,
    variants: List<String>,
    kind: String,
    failed: LibraryUiState.AggregateGroup,
    runner: ComicAggregateSearch,
    current: () -> Boolean,
    activeSource: () -> BookSource?,
    publish: (LibraryUiState.AggregateGroup) -> Unit,
) {
    fun valid() = current() && activeSource() === source && source.canRetryAggregate(kind)
    if (!valid() || keyword.isBlank() || failed.sourceId != source.id || !failed.canRetry()) return
    if (source.capabilities.searchRequiresLogin) {
        val signedIn = try { source.isLoggedIn() } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) { false }
        if (!signedIn || !valid()) return
    }

    var final: LibraryUiState.AggregateGroup? = null
    publish(failed.copy(loading = true))
    try {
        // Reuse the source runner (same cooldown, transport, headers, original query and known aliases).
        runner.search(listOf(source), keyword, { variants }) { update ->
            if (valid()) {
                if (!update.loading) final = update
                publish(update)
            }
        }
    } finally {
        // Do not publish back into a replaced query. If the site deactivated mid-flight,
        // clear that group's loading state without exposing its newly returned content.
        if (current() && final == null) publish(failed)
    }
}
