package com.example.ui.pixiv

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.SystemClock
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.example.i18n.tr
import com.example.ui.feedback.LocalReduceMotion
import com.example.ui.wenku.LocalWenkuReduceMotion
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.RandomAccessFile
import java.util.zip.CRC32
import java.util.zip.ZipFile

private const val MAX_ARCHIVE_BYTES = 32L * 1024 * 1024
private const val MAX_ENTRY_BYTES = 8L * 1024 * 1024
private const val MAX_FRAMES = 300
private const val MAX_NATIVE_FRAME_PIXELS = 64_000_000L
private const val MAX_DECODED_FRAME_PIXELS = 2_000_000L
private val frameNamePattern = Regex("^[A-Za-z0-9_-]{1,96}\\.(jpg|jpeg|png|webp)$", RegexOption.IGNORE_CASE)

internal data class PixivUgoiraFrame(val fileName: String, val delayMillis: Int)

/** The input owns a new stream on each call; it must come from a verified, authorized provider. */
internal data class PixivUgoiraMedia(
    val frames: List<PixivUgoiraFrame>,
    val openArchive: suspend () -> InputStream,
)

internal suspend fun validatePixivUgoiraArchive(file: File, frames: List<PixivUgoiraFrame>) =
    withContext(Dispatchers.IO) {
        if (frames.size !in 1..MAX_FRAMES || file.length() !in 1..MAX_ARCHIVE_BYTES) {
            throw IOException("Invalid animation size")
        }
        val expected = LinkedHashSet<String>()
        for ((name, duration) in frames) {
            if (!frameNamePattern.matches(name) || duration !in 10..60_000 || !expected.add(name)) {
                throw IOException("Invalid animation frame metadata")
            }
        }

        checkPixivZipDirectory(file, frames.size)
        ZipFile(file).use { zip ->
            if (zip.size() != frames.size) throw IOException("Unexpected animation member count")
            val seen = HashSet<String>()
            val members = zip.entries()
            val buffer = ByteArray(32 * 1024)
            var total = 0L
            while (members.hasMoreElements()) {
                ensureActive()
                val member = members.nextElement()
                if (member.isDirectory || member.name !in expected || !seen.add(member.name) ||
                    member.size !in 1..MAX_ENTRY_BYTES || member.crc < 0
                ) throw IOException("Unexpected animation member")
                val crc = CRC32()
                var bytes = 0L
                zip.getInputStream(member).use { input ->
                    while (true) {
                        ensureActive()
                        val count = input.read(buffer)
                        if (count < 0) break
                        crc.update(buffer, 0, count)
                        bytes += count
                        total += count
                        if (bytes > MAX_ENTRY_BYTES || total > MAX_ARCHIVE_BYTES) {
                            throw IOException("Animation expansion limit exceeded")
                        }
                    }
                }
                if (bytes != member.size || crc.value != member.crc) {
                    throw IOException("Invalid animation member integrity")
                }
            }
            if (seen != expected) throw IOException("Missing animation frame")
        }
    }

/** Bound central-directory entry allocation before opening ZipFile; Zip64/multi-disk are unsupported. */
private fun checkPixivZipDirectory(file: File, expectedEntries: Int) {
    val size = file.length()
    val tailSize = minOf(size, 65_557L).toInt()
    if (tailSize < 22) throw IOException("Truncated animation ZIP")
    val tail = ByteArray(tailSize)
    RandomAccessFile(file, "r").use {
        it.seek(size - tailSize)
        it.readFully(tail)
    }
    fun u8(i: Int): Int = tail[i].toInt() and 255
    fun u16(i: Int): Int = u8(i) or (u8(i + 1) shl 8)
    fun u32(i: Int): Long = u16(i).toLong() or (u16(i + 2).toLong() shl 16)
    for (i in tailSize - 22 downTo 0) {
        if (u32(i) != 0x06054b50L || i + 22 + u16(i + 20) != tailSize) continue
        val directorySize = u32(i + 12)
        val directoryStart = u32(i + 16)
        val footerStart = size - tailSize + i
        if (u16(i + 4) == 0 && u16(i + 6) == 0 && u16(i + 8) == expectedEntries &&
            u16(i + 10) == expectedEntries && directoryStart + directorySize == footerStart &&
            directorySize in (46L * expectedEntries)..(132_000L * expectedEntries)
        ) return
        throw IOException("Unsupported animation ZIP directory")
    }
    throw IOException("Missing animation ZIP directory")
}

private fun ZipFile.decodeFrame(frame: PixivUgoiraFrame): Bitmap {
    val entry = getEntry(frame.fileName) ?: throw IOException("Missing animation frame")
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    getInputStream(entry).use { BitmapFactory.decodeStream(it, null, bounds) }
    val w = bounds.outWidth
    val h = bounds.outHeight
    if (bounds.outMimeType !in setOf("image/jpeg", "image/png", "image/webp") ||
        w <= 0 || h <= 0 || w.toLong() * h > MAX_NATIVE_FRAME_PIXELS || maxOf(w, h) > 16_384
    ) throw IOException("Unsupported animation frame")
    var sample = 1
    while (((w + sample - 1) / sample).toLong() * ((h + sample - 1) / sample) > MAX_DECODED_FRAME_PIXELS) {
        sample *= 2
    }
    return getInputStream(entry).use {
        BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply {
            inSampleSize = sample
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }) ?: throw IOException("Unreadable animation frame")
    }
}

/** No extraction to paths from the archive. At most one displayed frame is retained. */
@Composable
internal fun PixivUgoiraPlayer(media: PixivUgoiraMedia, title: String, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val reducedMotion = LocalReduceMotion.current || LocalWenkuReduceMotion.current
    var playing by remember(media) { mutableStateOf(false) }
    var bitmap by remember(media) { mutableStateOf<Bitmap?>(null) }
    var failed by remember(media) { mutableStateOf(false) }
    var loading by remember(media) { mutableStateOf(true) }
    var retry by remember(media) { mutableIntStateOf(0) }
    var frameIndex by remember(media) { mutableIntStateOf(0) }
    var stagedFile by remember(media) { mutableStateOf<File?>(null) }

    LaunchedEffect(reducedMotion) { if (reducedMotion) playing = false }

    LaunchedEffect(media, retry) {
        val frames = media.frames.toList()
        loading = true
        failed = false
        var temporary: File? = null
        try {
            withContext(Dispatchers.IO) {
                val createdFile = File.createTempFile("pixiv-ugoira-", ".zip", context.cacheDir)
                temporary = createdFile // retain the path even if withContext is cancelled on return
                media.openArchive().use { input ->
                    createdFile.outputStream().use { output ->
                        val buffer = ByteArray(32 * 1024)
                        var total = 0L
                        while (true) {
                            ensureActive()
                            val bytes = input.read(buffer)
                            if (bytes < 0) break
                            total += bytes
                            if (total > MAX_ARCHIVE_BYTES) throw IOException("Animation ZIP too large")
                            output.write(buffer, 0, bytes)
                        }
                    }
                }
                validatePixivUgoiraArchive(createdFile, frames)
            }
            val file = checkNotNull(temporary)
            bitmap = withContext(Dispatchers.IO) { ZipFile(file).use { it.decodeFrame(frames.first()) } }
            stagedFile = file
            loading = false
            kotlinx.coroutines.awaitCancellation()
        } catch (c: CancellationException) {
            throw c
        } catch (_: Exception) {
            failed = true
            loading = false
        } finally {
            stagedFile = null
            withContext(kotlinx.coroutines.NonCancellable + Dispatchers.IO) { temporary?.delete() }
        }
    }

    val file = stagedFile
    LaunchedEffect(file, playing, lifecycle) {
        if (file == null || !playing) return@LaunchedEffect
        val frames = media.frames
        try {
            lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
                while (true) {
                    val current = frameIndex
                    val began = SystemClock.uptimeMillis()
                    val next = (current + 1) % frames.size
                    val nextBitmap = withContext(Dispatchers.IO) { ZipFile(file).use { it.decodeFrame(frames[next]) } }
                    val wait = frames[current].delayMillis - (SystemClock.uptimeMillis() - began)
                    if (wait > 0) delay(wait)
                    bitmap = nextBitmap
                    frameIndex = next
                }
            }
        } catch (c: CancellationException) {
            throw c
        } catch (_: Exception) {
            playing = false
            failed = true
        }
    }

    Column(modifier) {
        Box(Modifier.fillMaxWidth().height(280.dp), contentAlignment = Alignment.Center) {
            val frame = bitmap
            when {
                frame != null -> Image(remember(frame) { frame.asImageBitmap() }, title, Modifier.fillMaxWidth().height(280.dp), contentScale = ContentScale.Fit)
                loading -> CircularProgressIndicator()
                else -> Text(tr("动图暂不可用"))
            }
        }
        if (failed) {
            TextButton(onClick = { playing = false; frameIndex = 0; retry++ }) { Text(tr("重试动图")) }
        } else if (file != null && media.frames.size > 1) {
            LinearProgressIndicator(progress = (frameIndex + 1f) / media.frames.size, modifier = Modifier.fillMaxWidth())
            Row(Modifier.padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = { playing = !playing }) { Text(tr(if (playing) "暂停动图" else "播放动图")) }
                Text("${frameIndex + 1} / ${media.frames.size}")
            }
        }
    }
}
