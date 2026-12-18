package com.example.download

import kotlinx.coroutines.CancellationException

internal enum class DownloadQueueAction {
    Pause, Resume;

    fun accepts(status: DownloadStatus): Boolean = when (this) {
        Pause -> status == DownloadStatus.PENDING || status == DownloadStatus.DOWNLOADING
        Resume -> status == DownloadStatus.PAUSED
    }
}

internal data class DownloadQueueResult(val changed: Int = 0, val failed: Int = 0) {
    operator fun plus(other: DownloadQueueResult) = DownloadQueueResult(changed + other.changed, failed + other.failed)
}

internal suspend fun applyDownloadQueueAction(
    ids: Set<String>,
    update: suspend (String) -> Boolean,
): DownloadQueueResult {
    var changed = 0
    var failed = 0
    for (id in ids) {
        try {
            if (update(id)) changed++
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            failed++
        }
    }
    return DownloadQueueResult(changed, failed)
}
