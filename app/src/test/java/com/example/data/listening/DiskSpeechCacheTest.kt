package com.example.data.listening

import com.example.data.SpeechSource
import java.io.File
import java.util.Locale
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class DiskSpeechCacheTest {
    @get:Rule val temp = TemporaryFolder()

    private fun key(text: String = "Example", source: SpeechSource = SpeechSource.Edge, fingerprint: String = "") =
        SegmentKey(text, Locale.US, source, "en-US-ExampleNeural", 1f, 1f, fingerprint)

    private fun audio(source: SpeechSource = SpeechSource.Edge, ephemeral: Boolean = false): CachedAudio {
        val file = temp.newFile().apply { writeBytes(byteArrayOf(1, 2, 3, 4)) }
        val timeline = ClauseTimeline(listOf(TimedSpan(0, 7, 10, 800)), TimingSource.Boundary, 800)
        return CachedAudio(file, file.length(), timeline, 800, source, ephemeral = ephemeral)
    }

    @Test fun clipsSurviveRestartWithTimingAndOrphansAreSwept() {
        val folder = temp.newFolder()
        val first = DiskSpeechCache(folder)
        val input = audio()
        val stored = requireNotNull(first.put(key(), input))
        assertTrue(stored.persistent)
        assertFalse(folder.listFiles().orEmpty().any { it.name.endsWith(".tmp") })
        val tempFile = File(folder, "interrupted.meta.json.tmp").apply { writeText("partial") }
        val orphan = File(folder, "a".repeat(64) + ".audio").apply { writeText("orphan") }
        val orphanMeta = File(folder, "b".repeat(64) + ".meta.json").apply { writeText("{}") }
        val unrelated = File(folder, "keep.txt").apply { writeText("keep") }
        stored.file.setLastModified(1000)

        val reopened = requireNotNull(DiskSpeechCache(folder).get(key()))
        assertArrayEquals(input.file.readBytes(), reopened.file.readBytes())
        assertEquals(input.timeline?.spans, reopened.timeline?.spans)
        assertEquals(TimingSource.Boundary, reopened.timeline?.source)
        assertEquals(800, reopened.durationMs)
        assertEquals(SpeechSource.Edge, reopened.actualSource)
        assertTrue(reopened.file.lastModified() > 1000)
        assertFalse(tempFile.exists())
        assertFalse(orphan.exists())
        assertFalse(orphanMeta.exists())
        assertTrue(unrelated.exists())
    }

    @Test fun capsBytesAndEntriesWithoutRemovingFilesPinnedByPlayers() {
        val folder = temp.newFolder()
        val cache = DiskSpeechCache(folder, maxEntries = 2)
        val first = requireNotNull(cache.put(key("first"), audio()))
        first.file.setLastModified(1000)
        assertTrue(cache.pin(first.file))
        assertTrue(cache.pin(first.file))
        cache.unpin(first.file)
        val second = requireNotNull(cache.put(key("second"), audio()))
        second.file.setLastModified(2000)
        val third = requireNotNull(cache.put(key("third"), audio()))
        assertTrue(first.file.exists())
        assertFalse(second.file.exists())
        assertTrue(third.file.exists())
        cache.markInvalid(first.file)
        assertNull(cache.get(key("first")))
        cache.trim()
        assertTrue(first.file.exists())
        cache.unpin(first.file)
        cache.trim()
        assertFalse(first.file.exists())
        assertNull(DiskSpeechCache(folder, maxBytes = 1).get(key("third")))
    }

    @Test fun fallbackCannotPoisonPrimaryAndCustomEndpointsHaveSeparateKeys() {
        val cache = DiskSpeechCache(temp.newFolder())
        val fallback = audio(SpeechSource.System, ephemeral = true)
        val discarded = mutableListOf<File>()
        val queue = SpeechQueue { discarded += it }
        assertNull(cache.put(key(), fallback))
        assertNull(cache.put(key(source = SpeechSource.System), fallback))
        assertFalse(queue.put(key(), fallback, queue.generation, emptySet()))
        assertNull(queue[key()])
        assertNull(cache.get(key()))
        assertEquals(listOf(fallback.file), discarded)

        val one = providerFingerprint("https://example.invalid/api", "tts-1")
        val two = providerFingerprint("https://example.invalid/api", "tts-2")
        assertEquals(64, one.length)
        assertNotEquals(one, two)
        assertNotEquals(one, providerFingerprint("https://other.invalid/api", "tts-1"))
        val first = key(source = SpeechSource.Custom, fingerprint = one)
        val second = key(source = SpeechSource.Custom, fingerprint = two)
        val stored = requireNotNull(cache.put(first, audio(SpeechSource.Custom)))
        assertNull(cache.get(second))
        assertNotEquals(stored.file, cache.put(second, audio(SpeechSource.Custom))?.file)
        assertTrue(queue.put(first, stored, queue.generation, emptySet()))
        queue.clear()
        assertTrue(stored.file.exists())
    }

    @Test fun invalidatedEntriesCanBeRepublishedBeforeTrim() {
        val cache = DiskSpeechCache(temp.newFolder())
        val target = requireNotNull(cache.put(key(), audio())).file
        val fresh = audio().also { it.file.writeBytes(byteArrayOf(5, 6, 7, 8)) }
        cache.markInvalid(target)
        val stored = requireNotNull(cache.put(key(), fresh))
        assertEquals(target, stored.file)
        assertTrue(cache.trim())
        assertArrayEquals(fresh.file.readBytes(), requireNotNull(cache.get(key())).file.readBytes())

        cache.markInvalid(target)
        assertTrue(cache.trim(keep = target))
        assertTrue(target.isFile)
    }
}
