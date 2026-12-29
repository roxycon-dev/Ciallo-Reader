package com.example.data.listening

import com.example.data.SpeechSource
import java.io.File
import java.util.Locale

internal data class SegmentKey(
    val text: String, val locale: Locale, val source: SpeechSource, val voice: String,
    val pace: Float, val pitch: Float, val providerFingerprint: String = "",
)

internal data class CachedAudio(
    val file: File,
    val sizeBytes: Long,
    val timeline: ClauseTimeline?,
    val durationMs: Int,
    val actualSource: SpeechSource,
    val ephemeral: Boolean = false,
    val persistent: Boolean = false,
)

internal data class QueueLimits(val ahead: Int, val concurrency: Int)

internal fun SpeechSource.queueLimits(): QueueLimits = when (this) {
    SpeechSource.System, SpeechSource.Custom -> QueueLimits(2, 1)
    SpeechSource.Edge -> QueueLimits(3, 2)
}

internal class SpeechQueue(private val discard: (File) -> Unit) {
    private val cache = LinkedHashMap<SegmentKey, CachedAudio>(24, .75f, true)
    var generation: Long = 0
        private set

    operator fun get(key: SegmentKey): CachedAudio? = cache[key]?.takeIf {
        !it.persistent || it.file.isFile
    }

    private fun discardTemporary(audio: CachedAudio) {
        if (!audio.persistent) discard(audio.file)
    }
    fun invalidate() { generation++ }

    fun put(key: SegmentKey, audio: CachedAudio, token: Long, protected: Set<SegmentKey>): Boolean {
        if (token != generation || audio.actualSource != key.source) {
            discardTemporary(audio)
            return false
        }
        cache.put(key, audio)?.takeIf { it.file != audio.file }?.let(::discardTemporary)
        while (cache.size > 24 || cache.values.sumOf { it.sizeBytes } > 24L * 1024 * 1024) {
            val oldest = cache.keys.firstOrNull { it != key && it !in protected } ?: break
            remove(oldest)
        }
        return true
    }

    fun remove(key: SegmentKey) { cache.remove(key)?.let(::discardTemporary) }
    fun takeEphemeral(key: SegmentKey) { if (cache[key]?.ephemeral == true) cache.remove(key) }
    fun clearEphemeral() { cache.entries.filter { it.value.ephemeral }.map { it.key }.forEach(::remove) }
    fun clearSource(source: SpeechSource) { cache.keys.filter { it.source == source }.forEach(::remove) }
    fun clear() { cache.keys.toList().forEach(::remove) }
}
