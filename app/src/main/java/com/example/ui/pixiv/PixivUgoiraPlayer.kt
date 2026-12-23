package com.example.ui.pixiv

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.SystemClock
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.example.i18n.tr
import com.example.ui.feedback.LocalReduceMotion
import com.example.ui.wenku.LocalWenkuReduceMotion
import com.example.ui.wenku.PaperCrystal
import com.example.ui.wenku.crystalRim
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
    var offset = -1
    for (index in tailSize - 22 downTo 0) {
        if (tail[index] == 0x50.toByte() && tail[index + 1] == 0x4b.toByte() &&
            tail[index + 2] == 0x05.toByte() && tail[index + 3] == 0x06.toByte()
        ) {
            offset = index
            break
        }
    }
    if (offset < 0 || tailSize - offset < 22) throw IOException("Missing ZIP directory")
    fun u16(delta: Int): Int = (tail[offset + delta].toInt() and 0xff) or ((tail[offset + delta + 1].toInt() and 0xff) shl 8)
    fun u32(delta: Int): Long = (tail[offset + delta].toLong() and 0xff) or
        ((tail[offset + delta + 1].toLong() and 0xff) shl 8) or
        ((tail[offset + delta + 2].toLong() and 0xff) shl 16) or
        ((tail[offset + delta + 3].toLong() and 0xff) shl 24)
    val commentLength = u16(20)
    val entriesOnDisk = u16(8)
    val totalEntries = u16(10)
    val directorySize = u32(12)
    val directoryOffset = u32(16)
    if (offset + 22 + commentLength != tailSize || u16(4) != 0 || u16(6) != 0 ||
        entriesOnDisk != expectedEntries || totalEntries != expectedEntries ||
        directorySize == 0xffff_ffffL || directoryOffset == 0xffff_ffffL || directoryOffset + directorySize > size - tailSize + offset
    ) throw IOException("Unsupported animation ZIP directory")
}

private fun ZipFile.decodeFrame(frame: PixivUgoiraFrame): Bitmap {
    val entry = getEntry(frame.fileName) ?: throw IOException("Missing animation frame")
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    getInputStream(entry).use { BitmapFactory.decodeStream(it, null, bounds) }
    val width = bounds.outWidth.toLong()
    val height = bounds.outHeight.toLong()
    if (width <= 0 || height <= 0 || width * height > MAX_NATIVE_FRAME_PIXELS) {
        throw IOException("Unsupported animation frame dimensions")
    }
    var sample = 1
    while ((width / sample) * (height / sample) > MAX_DECODED_FRAME_PIXELS) sample *= 2
    val options = BitmapFactory.Options().apply {
        inSampleSize = sample
        inPreferredConfig = Bitmap.Config.RGB_565
    }
    return getInputStream(entry).use { BitmapFactory.decodeStream(it, null, options) }
        ?: throw IOException("Could not decode animation frame")
}

@Composable
internal fun PixivUgoiraPlayer(
    media: PixivUgoiraMedia,
    title: String,
    modifier: Modifier = Modifier,
    aspectRatio: Float = 1f,
) {
    val context = LocalContext.current.applicationContext
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val reduceMotion = LocalReduceMotion.current || LocalWenkuReduceMotion.current
    var stagedFile by remember(media) { mutableStateOf<File?>(null) }
    var bitmap by remember(media) { mutableStateOf<Bitmap?>(null) }
    var frameIndex by remember(media) { mutableIntStateOf(0) }
    var playing by remember(media) { mutableStateOf(!reduceMotion) }
    var loading by remember(media) { mutableStateOf(true) }
    var failed by remember(media) { mutableStateOf(false) }
    var retry by remember(media) { mutableIntStateOf(0) }

    LaunchedEffect(media, retry) {
        val frames = media.frames.toList()
        loading = true
        failed = false
        var temporary: File? = null
        try {
            withContext(Dispatchers.IO) {
                val createdFile = File.createTempFile("pixiv-ugoira-", ".zip", context.cacheDir)
                temporary = createdFile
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

    val progress = if (media.frames.isEmpty()) 0f else (frameIndex + 1f) / media.frames.size
    Box(
        modifier
            .aspectRatio(aspectRatio.coerceIn(0.6f, 2.0f))
            .clip(PaperCrystal.Panel)
            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f))
            .crystalRim(PaperCrystal.Panel, strength = 0.7f)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                enabled = file != null && media.frames.size > 1,
                role = Role.Button,
                onClickLabel = tr(if (playing) "暂停动图" else "播放动图"),
                onClick = { playing = !playing },
            ),
        contentAlignment = Alignment.Center,
    ) {
        val frame = bitmap
        when {
            frame != null -> Image(
                remember(frame) { frame.asImageBitmap() },
                title,
                Modifier.fillMaxSize(),
                contentScale = ContentScale.Fit,
            )
            loading -> CircularProgressIndicator(Modifier.size(30.dp), strokeWidth = 2.5.dp)
            else -> Text(tr("动图暂不可用"), color = MaterialTheme.colorScheme.onSurfaceVariant)
        }

        AnimatedVisibility(
            visible = file != null && !playing && media.frames.size > 1,
            enter = fadeIn(),
            exit = fadeOut(),
        ) {
            Box(
                Modifier
                    .size(56.dp)
                    .clip(CircleShape)
                    .background(Color(0xB81E1C22))
                    .crystalRim(CircleShape, strength = 0.6f),
                contentAlignment = Alignment.Center,
            ) {
                Icon(Icons.Rounded.PlayArrow, contentDescription = tr("播放动图"), tint = Color.White, modifier = Modifier.size(32.dp))
            }
        }

        if (failed) {
            val retryInteraction = remember { MutableInteractionSource() }
            Row(
                Modifier
                    .align(Alignment.BottomCenter)
                    .padding(12.dp)
                    .pixivSpringPress(retryInteraction, pressedScale = 0.94f)
                    .clip(PaperCrystal.Pill)
                    .background(Color(0xC81E1C22))
                    .crystalRim(PaperCrystal.Pill, strength = 0.6f)
                    .clickable(retryInteraction, null, role = Role.Button) {
                        playing = false; frameIndex = 0; retry++
                    }
                    .padding(horizontal = 14.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Icon(Icons.Rounded.Refresh, null, tint = Color.White, modifier = Modifier.size(16.dp))
                Text(tr("重试动图"), color = Color.White, style = MaterialTheme.typography.labelLarge)
            }
        } else if (file != null && media.frames.size > 1) {
            Row(
                Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .padding(10.dp)
                    .clip(PaperCrystal.Pill)
                    .background(Color(0xB81E1C22))
                    .crystalRim(PaperCrystal.Pill, strength = 0.5f)
                    .padding(horizontal = 12.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Icon(
                    imageVector = if (playing) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                    contentDescription = tr(if (playing) "暂停动图" else "播放动图"),
                    tint = Color.White,
                    modifier = Modifier.size(20.dp),
                )
                LinearProgressIndicator(
                    progress = { progress },
                    modifier = Modifier.weight(1f),
                    color = Color.White,
                    trackColor = Color.White.copy(alpha = 0.28f),
                    strokeCap = StrokeCap.Round,
                )
                Text(
                    "${frameIndex + 1} / ${media.frames.size}",
                    color = Color.White,
                    style = MaterialTheme.typography.labelSmall,
                )
            }
        }
    }
}
