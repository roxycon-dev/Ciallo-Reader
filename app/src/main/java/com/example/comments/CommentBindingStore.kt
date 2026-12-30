package com.example.comments

import android.os.Build
import android.system.Os
import android.util.AtomicFile
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONTokener
import java.io.File
import java.io.FileNotFoundException
import java.nio.file.Files
import java.nio.file.StandardCopyOption

class CommentBindingStore(
    private val file: File, private val dispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val now: () -> Long = System::currentTimeMillis,
) {
    // AtomicFile reserves .bak for recovery on older Android versions. Stage separately so
    // the corrupt input can remain at the requested backup path after subsequent writes.
    private val staging = AtomicFile(File(file.path + ".pending"))
    private val backup = File(file.path + ".bak")
    private val lock = fileLocks[(file.absoluteFile.normalize().path.hashCode() and Int.MAX_VALUE) % fileLocks.size]

    suspend fun get(localBookKey: String): CommentSourceBinding? = getSet(localBookKey)?.primaryBinding()
    suspend fun getSet(localBookKey: String): CommentBindingSet? = disk { read()[localBookKey] }

    suspend fun saveSet(value: CommentBindingSet) = changeSet(value.localBookKey) { value }
        .let { Unit }

    suspend fun save(binding: CommentSourceBinding) {
        changeSet(binding.localBookKey) { previous ->
            if (binding.providerId.isBlank()) singleSet(binding.copy(updatedAtMs = now()))
            else (previous ?: singleSet(binding)).withSource(binding.copy(updatedAtMs = now()), select = true)
        }
    }

    internal suspend fun saveMatch(binding: CommentSourceBinding): CommentSourceBinding {
        val set = changeSet(binding.localBookKey) { previous ->
            val current = previous?.sources?.firstOrNull { it.providerId == binding.providerId }
            val changedAt = now()
            val updated = binding.copy(
                chapterOffset = current?.takeIf { it.remoteBookId == binding.remoteBookId }?.chapterOffset ?: 0,
                disabled = current?.disabled ?: (previous?.primaryBinding()?.let { it.providerId.isBlank() && it.disabled } == true),
                manual = true, updatedAtMs = changedAt,
                boundAt = current?.takeIf { it.remoteBookId == binding.remoteBookId }?.boundAt ?: changedAt,
                scope = commentSourceScope(binding.providerId),
            )
            (previous ?: singleSet(updated)).withSource(updated, select = true).copy(mode = CommentBindingMode.SINGLE)
        }
        return checkNotNull(set?.sources?.firstOrNull { it.providerId == binding.providerId })
    }

    internal suspend fun saveIfAbsent(binding: CommentSourceBinding): CommentSourceBinding =
        changeSet(binding.localBookKey) { current ->
            if (current == null) singleSet(binding) else if (current.primaryBinding() == null &&
                binding.providerId !in current.excludedProviderIds) current.withSource(binding) else current
        }?.primaryBinding() ?: binding.copy(disabled = true)

    internal suspend fun replaceIfAuto(
        expected: CommentSourceBinding, replacement: CommentSourceBinding,
    ): CommentSourceBinding? = changeSet(expected.localBookKey) { previous ->
        val current = previous?.primaryBinding()
        if (current != expected || current.manual || current.disabled) previous
        else previous.copy(sources = previous.sources.filterNot { it.providerId == expected.providerId })
            .withSource(replacement.copy(updatedAtMs = now()), select = true)
    }?.primaryBinding()

    suspend fun clear(localBookKey: String) {
        changeSet(localBookKey) { null }
    }

    suspend fun setMode(localBookKey: String, mode: CommentBindingMode, providerId: String? = null): CommentBindingSet? =
        changeSet(localBookKey) { set ->
            set?.copy(mode = mode, activeProviderId = providerId ?: set.activeProviderId)
        }

    suspend fun upsertSource(binding: CommentSourceBinding, maxReviews: Int = 2): CommentBindingSet? =
        changeSet(binding.localBookKey) { previous ->
            val changedAt = now()
            val current = previous?.sources?.firstOrNull { it.providerId == binding.providerId }
            val value = binding.copy(updatedAtMs = changedAt,
                boundAt = current?.takeIf { it.remoteBookId == binding.remoteBookId }?.boundAt ?: changedAt)
            val base = previous ?: singleSet(value)
            base.withSource(value, maxReviews = maxReviews)
        }

    suspend fun removeSource(localBookKey: String, providerId: String): CommentBindingSet? =
        changeSet(localBookKey) { previous ->
            val set = previous ?: CommentBindingSet(localBookKey = localBookKey)
            set.copy(sources = set.sources.filterNot { it.providerId == providerId },
                excludedProviderIds = set.excludedProviderIds + providerId,
                activeProviderId = set.activeProviderId.takeUnless { it == providerId })
        }

    suspend fun setSourceDisabled(localBookKey: String, providerId: String, disabled: Boolean): CommentSourceBinding? =
        changeSource(localBookKey, providerId) { it.copy(disabled = disabled) }

    suspend fun updateSourceChapterOffset(localBookKey: String, providerId: String, delta: Int): CommentSourceBinding? =
        changeSource(localBookKey, providerId) { shifted(it, delta) }

    suspend fun updateChapterOffset(localBookKey: String, delta: Int): CommentSourceBinding? =
        changeSource(localBookKey) { shifted(it, delta) }

    suspend fun setDisabled(localBookKey: String, disabled: Boolean): CommentSourceBinding? =
        changeSet(localBookKey) { previous ->
            val current = previous?.primaryBinding()
            when {
                !disabled && current?.providerId.isNullOrEmpty() -> null
                current == null -> singleSet(CommentSourceBinding(localBookKey, "", "", "", "", disabled = true, updatedAtMs = now()))
                else -> previous.withSource(current.copy(disabled = disabled, updatedAtMs = now()), select = true)
            }
        }?.let { set -> set.sources.firstOrNull { it.providerId == set.activeProviderId } ?: set.primaryBinding() }

    internal suspend fun changeSet(
        localBookKey: String, update: (CommentBindingSet?) -> CommentBindingSet?,
    ): CommentBindingSet? = disk {
        val values = read()
        val previous = values[localBookKey]
        val updated = update(previous)
        if (updated != previous) {
            if (updated == null) values.remove(localBookKey) else values[localBookKey] = updated
            write(values)
        }
        updated
    }

    private suspend fun changeSource(
        localBookKey: String, providerId: String? = null, update: (CommentSourceBinding) -> CommentSourceBinding,
    ): CommentSourceBinding? {
        var updated: CommentSourceBinding? = null
        changeSet(localBookKey) { set ->
            val current = if (providerId == null) set?.primaryBinding()
                else set?.sources?.firstOrNull { it.providerId == providerId }
            if (current == null || set == null) set else {
                val value = update(current).copy(updatedAtMs = now())
                updated = value
                set.copy(sources = set.sources.map { if (it.providerId == current.providerId) value else it })
            }
        }
        return updated
    }

    private fun shifted(source: CommentSourceBinding, delta: Int) = source.copy(
        chapterOffset = (source.chapterOffset.toLong() + delta).coerceIn(Int.MIN_VALUE.toLong(), Int.MAX_VALUE.toLong()).toInt(),
    )

    private fun singleSet(source: CommentSourceBinding) = CommentBindingSet(
        localBookKey = source.localBookKey, activeProviderId = source.providerId, sources = listOf(source),
    )

    private fun CommentBindingSet.withSource(
        source: CommentSourceBinding, select: Boolean = false, maxReviews: Int = 2,
    ): CommentBindingSet {
        val next = sources.filter { it.providerId.isNotBlank() && it.providerId != source.providerId }.toMutableList()
        fun scopeOf(binding: CommentSourceBinding) =
            if (binding.providerId in reviewOnlyCommentProviders) SourceScope.BOOK_REVIEW else binding.scope
        val scope = scopeOf(source)
        val limit = if (scope == SourceScope.CHAPTER) 3 else maxReviews
        val scoped = next.filter { scopeOf(it) == scope }
        if (scoped.size >= limit || next.size >= 4) {
            val pool = if (scoped.size >= limit) scoped else next
            val evict = pool.filterNot { it.manual || it.disabled }.maxByOrNull { aggregationPriority(it.providerId) } ?: return this
            next.remove(evict)
        }
        next.add(source)
        return copy(
            sources = next,
            activeProviderId = if (select || activeProviderId !in next.map { it.providerId }) source.providerId else activeProviderId,
            excludedProviderIds = excludedProviderIds - source.providerId,
        )
    }

    private suspend fun <T> disk(block: () -> T): T = withContext(dispatcher) { synchronized(lock, block) }

    private fun decode(input: File): MutableMap<String, CommentBindingSet> {
        val json = JSONTokener(input.readText(Charsets.UTF_8))
        val entries = json.nextValue() as? JSONArray ?: throw JSONException("Expected binding array")
        if (json.nextClean() != '\u0000') throw JSONException("Unexpected binding data")
        return (0 until entries.length()).map { CommentJson.bindingSet(entries.getJSONObject(it)) }
            .associateByTo(linkedMapOf()) { it.localBookKey }
    }

    private fun read(): MutableMap<String, CommentBindingSet> {
        // A valid .bak can come from a v1 AtomicFile interrupted during a write.
        if (backup.isFile) {
            try {
                val recovered = decode(backup)
                replaceFile(backup, file)
                return recovered
            } catch (_: JSONException) {
                // Keep the corrupt backup for inspection.
            }
        }
        if (!file.isFile) return linkedMapOf()
        return try {
            decode(file)
        } catch (_: JSONException) {
            replaceFile(file, backup)
            linkedMapOf()
        }
    }

    private fun write(values: Map<String, CommentBindingSet>) {
        staging.writeCommentArray(JSONArray(values.values.map(CommentJson::bindingSet)))
        replaceFile(staging.baseFile, file)
    }

    private companion object {
        val fileLocks = Array(16) { Any() }
    }

    private fun replaceFile(from: File, to: File) {
        if (Build.VERSION.SDK_INT >= 26) {
            Files.move(from.toPath(), to.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
        } else {
            Os.rename(from.path, to.path)
        }
    }
}

internal fun AtomicFile.readCommentArray(): JSONArray = try {
    JSONArray(openRead().bufferedReader(Charsets.UTF_8).use { it.readText() })
} catch (e: FileNotFoundException) {
    if (baseFile.exists()) throw e
    JSONArray()
}

internal fun AtomicFile.writeCommentArray(value: JSONArray) {
    val stream = startWrite()
    try {
        stream.write(value.toString().toByteArray(Charsets.UTF_8))
        finishWrite(stream)
    } catch (e: Exception) {
        failWrite(stream)
        throw e
    }
}
