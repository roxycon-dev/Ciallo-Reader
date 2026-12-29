package com.example.data.listening

import com.example.data.SpeechSource
import java.io.File
import java.security.MessageDigest
import org.json.JSONArray
import org.json.JSONObject

internal fun providerFingerprint(url: String, model: String): String = sha256("$url|$model")

private fun sha256(value: String): String = MessageDigest.getInstance("SHA-256")
    .digest(value.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }

internal class DiskSpeechCache(
    private val folder: File,
    private val maxBytes: Long = 64L * 1024 * 1024,
    private val maxEntries: Int = 300,
) {
    private val pinLock = Any()
    private val activeFiles = mutableMapOf<File, Int>()
    private val invalidFiles = mutableSetOf<File>()
    private val audioName = Regex("[a-f0-9]{64}\\.audio")
    private val metadataName = Regex("[a-f0-9]{64}\\.meta\\.json")

    init {
        folder.mkdirs()
        folder.listFiles().orEmpty().forEach { file ->
            when {
                file.name.endsWith(".tmp") -> file.delete()
                audioName.matches(file.name) && !metadata(file).isFile -> file.delete()
                metadataName.matches(file.name) &&
                    !File(folder, file.name.removeSuffix(".meta.json") + ".audio").isFile -> file.delete()
            }
        }
        trim()
    }

    private fun file(key: SegmentKey): File {
        val hash = sha256("v1|${key.source}|${key.providerFingerprint}|${key.voice}|${key.locale.toLanguageTag()}|" +
            "${key.pace}|${key.pitch}|${key.text}")
        return File(folder, "$hash.audio")
    }

    private fun metadata(audio: File) = File(folder, "${audio.nameWithoutExtension}.meta.json")

    @Synchronized
    fun get(key: SegmentKey): CachedAudio? {
        val audio = file(key)
        if (!audio.isFile || synchronized(pinLock) { audio in invalidFiles }) return null
        val result = runCatching {
            val json = JSONObject(metadata(audio).readText())
            val duration = json.getInt("durationMs")
            val actualSource = SpeechSource.valueOf(json.getString("actualSource"))
            require(actualSource == key.source && duration > 0 && audio.length() > 0)
            val timeline = if (json.isNull("timingSource")) null else {
                val spans = json.getJSONArray("spans")
                ClauseTimeline(List(spans.length()) { index ->
                    val span = spans.getJSONArray(index)
                    TimedSpan(span.getInt(0), span.getInt(1), span.getInt(2), span.getInt(3))
                }, TimingSource.valueOf(json.getString("timingSource")), duration)
            }
            CachedAudio(audio, audio.length(), timeline, duration, actualSource, persistent = true)
        }.getOrElse {
            invalidate(audio)
            return null
        }
        audio.setLastModified(System.currentTimeMillis())
        return result
    }

    @Synchronized
    fun put(key: SegmentKey, audio: CachedAudio): CachedAudio? {
        if (audio.ephemeral || audio.actualSource != key.source || maxEntries <= 0 ||
            audio.sizeBytes > maxBytes || audio.sizeBytes <= 0) return null
        get(key)?.let { return it }
        val target = file(key)
        synchronized(pinLock) {
            if (target in activeFiles) return null
            if (invalidFiles.remove(target)) delete(target)
        }
        val meta = metadata(target)
        val tempAudio = File(folder, "${target.name}.tmp")
        val tempMeta = File(folder, "${meta.name}.tmp")
        return runCatching {
            val json = JSONObject().put("durationMs", audio.durationMs).put("actualSource", audio.actualSource.name)
                .put("timingSource", audio.timeline?.source?.name ?: JSONObject.NULL)
                .put("spans", JSONArray().apply {
                    audio.timeline?.spans?.forEach { span ->
                        put(JSONArray(listOf(span.start, span.end, span.startMs, span.endMs)))
                    }
                })
            val payload = json.toString()
            if (audio.sizeBytes + payload.toByteArray().size > maxBytes) return null
            audio.file.copyTo(tempAudio, overwrite = true)
            tempMeta.writeText(payload)
            check(tempAudio.renameTo(target))
            if (!tempMeta.renameTo(meta)) {
                target.delete()
                error("Could not publish speech metadata")
            }
            target.setLastModified(System.currentTimeMillis())
            if (trim(keep = target)) audio.copy(file = target, persistent = true)
            else {
                invalidate(target)
                null
            }
        }.getOrNull().also {
            tempAudio.delete()
            tempMeta.delete()
        }
    }

    // Pins never wait for metadata parsing or audio file copies on the I/O dispatcher.
    fun pin(audio: File): Boolean = synchronized(pinLock) {
        if (audio in invalidFiles || !audio.isFile) return false
        activeFiles[audio] = (activeFiles[audio] ?: 0) + 1
        true
    }

    fun unpin(audio: File) = synchronized(pinLock) {
        val count = activeFiles[audio] ?: return
        if (count > 1) activeFiles[audio] = count - 1 else activeFiles.remove(audio)
        Unit
    }

    fun markInvalid(audio: File) {
        synchronized(pinLock) { invalidFiles.add(audio) }
    }

    private fun invalidate(audio: File) {
        synchronized(pinLock) {
            if (audio in activeFiles) invalidFiles.add(audio) else delete(audio)
        }
    }

    @Synchronized
    fun trim(keep: File? = null): Boolean {
        synchronized(pinLock) {
            invalidFiles.removeAll { audio ->
                if (audio == keep || audio in activeFiles) false else {
                    delete(audio)
                    true
                }
            }
        }
        val entries = folder.listFiles().orEmpty().filter { audioName.matches(it.name) && metadata(it).isFile }
            .sortedWith(compareBy(File::lastModified, File::getName))
        var count = entries.size
        var bytes = entries.sumOf { it.length() + metadata(it).length() }
        for (audio in entries) {
            if (count <= maxEntries && bytes <= maxBytes) break
            if (audio == keep) continue
            val size = audio.length() + metadata(audio).length()
            val removed = synchronized(pinLock) {
                if (audio in activeFiles) false else {
                    delete(audio)
                    true
                }
            }
            if (removed) {
                bytes -= size
                count--
            }
        }
        return count <= maxEntries && bytes <= maxBytes
    }

    private fun delete(audio: File) {
        audio.delete()
        metadata(audio).delete()
    }
}
