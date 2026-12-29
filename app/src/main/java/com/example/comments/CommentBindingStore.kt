package com.example.comments

import android.util.AtomicFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import java.io.File
import java.io.FileNotFoundException

class CommentBindingStore(file: File, private val now: () -> Long = System::currentTimeMillis) {
    private val atomic = AtomicFile(file)
    private val lock = Any()

    suspend fun get(localBookKey: String): CommentSourceBinding? = disk { read()[localBookKey] }

    suspend fun save(binding: CommentSourceBinding) = disk {
        val values = read()
        values[binding.localBookKey] = binding.copy(updatedAtMs = now())
        write(values)
    }

    internal suspend fun saveMatch(binding: CommentSourceBinding): CommentSourceBinding = disk {
        val values = read()
        val current = values[binding.localBookKey]
        val updated = binding.copy(
            chapterOffset = current?.takeIf { it.providerId == binding.providerId && it.remoteBookId == binding.remoteBookId }
                ?.chapterOffset ?: 0,
            disabled = current?.disabled == true,
            updatedAtMs = now(),
        )
        values[binding.localBookKey] = updated
        write(values)
        updated
    }

    internal suspend fun saveIfAbsent(binding: CommentSourceBinding): CommentSourceBinding = disk {
        val values = read()
        values[binding.localBookKey]?.let { return@disk it }
        values[binding.localBookKey] = binding
        write(values)
        binding
    }

    suspend fun clear(localBookKey: String) = disk {
        val values = read()
        if (values.remove(localBookKey) != null) write(values)
    }

    suspend fun updateChapterOffset(localBookKey: String, delta: Int): CommentSourceBinding? = change(localBookKey) {
        it.copy(chapterOffset = (it.chapterOffset.toLong() + delta).coerceIn(Int.MIN_VALUE.toLong(), Int.MAX_VALUE.toLong()).toInt())
    }

    suspend fun setDisabled(localBookKey: String, disabled: Boolean): CommentSourceBinding? = disk {
        val values = read()
        val current = values[localBookKey]
        if (!disabled && current?.providerId.isNullOrEmpty()) {
            if (values.remove(localBookKey) != null) write(values)
            return@disk null
        }
        val updated = (current ?: CommentSourceBinding(localBookKey, "", "", "", ""))
            .copy(disabled = disabled, updatedAtMs = now())
        values[localBookKey] = updated
        write(values)
        updated
    }

    private suspend fun change(
        localBookKey: String, update: (CommentSourceBinding) -> CommentSourceBinding,
    ): CommentSourceBinding? = disk {
        val values = read()
        val current = values[localBookKey] ?: return@disk null
        val updated = update(current).copy(updatedAtMs = now())
        values[localBookKey] = updated
        write(values)
        updated
    }

    private suspend fun <T> disk(block: () -> T): T = withContext(Dispatchers.IO) { synchronized(lock, block) }

    private fun read(): MutableMap<String, CommentSourceBinding> =
        atomic.readCommentArray().objects().map(CommentJson::binding).associateByTo(linkedMapOf()) { it.localBookKey }

    private fun write(values: Map<String, CommentSourceBinding>) =
        atomic.writeCommentArray(JSONArray(values.values.map(CommentJson::binding)))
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
