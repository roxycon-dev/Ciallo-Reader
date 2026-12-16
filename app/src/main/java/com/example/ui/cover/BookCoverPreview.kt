package com.example.ui.cover

import android.content.Context
import android.graphics.drawable.BitmapDrawable
import android.net.Uri
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.request.SuccessResult
import com.example.data.Book
import com.example.data.CoverInfo
import com.example.data.CoverTarget
import com.example.data.customCoverFile
import com.example.data.favorite.FavoriteEntity
import com.example.data.favorite.FavoriteItem
import com.example.i18n.tr
import com.example.library.GenericCoverLoader
import com.example.library.ZLibraryCoverLoader
import com.example.source.SourceManager
import com.example.ui.favorite.asShelfBook
import com.example.ui.favorite.favoriteCoverRequest
import com.example.ui.wenku.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

internal class CoverPreview(
    val source: CoverSource,
    val front: ImageBitmap,
    val volume: ImageBitmap,
    val spine: Int,
    val printed: Boolean,
    val custom: Boolean,
)

private fun CoverTarget.displayBook(): Book = when (this) {
    is CoverTarget.Shelf -> book
    is CoverTarget.Favorite -> FavoriteItem(favorite).asShelfBook()
}

// A path from restored metadata must not become a general file/content-URI reader.
private fun originalFile(context: Context, path: String?): File? {
    if (path.isNullOrBlank()) return null
    val raw = if (path.startsWith("file://")) Uri.parse(path).path ?: return null else path
    return runCatching {
        val root = context.filesDir.canonicalFile
        val file = File(raw).canonicalFile
        if (!file.isFile || !file.startsWith(root)) return null
        val parts = file.relativeTo(root).invariantSeparatorsPath.split('/')
        val group = parts.first()
        val allowed = group in setOf(
            "comic_covers", "epub_covers", "mobi_covers", "fb2_covers", "download_covers",
            "favorite_covers", "favorite_thumbs", "sample_comic",
        ) || ((group.startsWith("received_") || group.startsWith("restored_")) &&
            parts.getOrNull(1) == "files")
        file.takeIf { allowed }
    }.getOrNull()
}

private fun FavoriteEntity.remoteArtwork(context: Context, sources: SourceManager): CoverSource? {
    val url = coverUrl?.takeIf { it.startsWith("https://") || it.startsWith("http://") } ?: return null
    return CoverSource.image { edge ->
        val request = favoriteCoverRequest(context, url, sources.getSource(sourceId), attempt = 0)
            .newBuilder().allowHardware(false).size(edge, edge).build()
        val loader = if (sourceId == "zlibrary") ZLibraryCoverLoader.get(context) else GenericCoverLoader.get(context)
        ((loader.execute(request) as? SuccessResult)?.drawable as? BitmapDrawable)?.bitmap
    }
}

@Composable
internal fun rememberCoverPreview(target: CoverTarget, sources: SourceManager): CoverPreview? {
    val context = LocalContext.current
    val fonts = rememberShelfCoverFonts()
    val density = LocalDensity.current
    val dark = wenkuColors().isDark
    val preview by produceState<CoverPreview?>(null, target, dark, density, fonts, sources) {
        val book = target.displayBook()
        val fav = (target as? CoverTarget.Favorite)?.favorite
        val format = book.shelfFormat()
        val (custom, original) = withContext(Dispatchers.IO) {
            val file = customCoverFile(context.filesDir, fav?.customCoverPath ?: book.customCoverUri)
            val fallback = originalFile(context, if (fav != null) fav.localThumbPath else book.coverUri)
            file?.let { CoverSource.file(it) } to fallback?.let { CoverSource.file(it) }
        }
        val print = CoverSource.image { requested ->
            val edge = requested.coerceAtMost(CustomCoverEngine.HEIGHT)
            generateShelfCover(book.title, book.author, format, dark, edge * 5 / 7, edge, density, fonts)
                .asAndroidBitmap()
        }
        val candidates = listOfNotNull(custom, original, fav?.remoteArtwork(context, sources), print)
        for (candidate in candidates) {
            val bitmap = CustomCoverEngine.load(context, candidate, 504) ?: continue
            value = withContext(Dispatchers.Default) {
                val front = bitmap.asImageBitmap()
                val volume = rasterizeShelfCover(BitmapDrawable(context.resources, bitmap), 320, 500) ?: front
                CoverPreview(candidate, front, volume, CoverAtmosphereCache.spine(volume),
                    printed = candidate === print, custom = candidate === custom)
            }
            break
        }
    }
    return preview
}

@Composable
internal fun BookCoverPreview(info: CoverInfo, preview: CoverPreview?) {
    val book = remember(info.target, info.chapters.size) {
        val display = info.target.displayBook()
        // The two shelves calculate spine thickness using chapter count,
        // not the page count of a downloaded chapter.
        if (display.isComic && info.chapters.isNotEmpty()) display.copy(totalChapters = info.chapters.size)
        else display
    }
    val colors = wenkuColors()
    val accent = MaterialTheme.colorScheme.primary
    var spine by remember { mutableStateOf(false) }
    val wash = rememberCoverAtmosphere("edit:" + book.id + ":" + book.effectiveCoverUri,
        preview?.front?.asAndroidBitmap(), accent)
    Row(
        Modifier.fillMaxWidth().clip(PaperCrystal.Panel).coverWash(wash, .14f).padding(14.dp),
        horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically,
    ) {
        val face = Modifier.width(94.dp).aspectRatio(.72f)
        if (spine && preview != null) {
            SpinePreview(face.testTag("cover-preview-3d"), book, preview)
        } else {
            BookCoverFrame(face.testTag("cover-preview-2d"), reflected = wash, elevation = 4.dp) {
                if (preview != null) Image(preview.front, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
            }
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(7.dp)) {
            Text(book.title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold,
                color = colors.ink, maxLines = 3, overflow = TextOverflow.Ellipsis)
            val origin = when {
                preview == null -> tr("正在准备图片…")
                preview.custom -> tr("自定义封面")
                preview.printed -> tr("自动排版封面")
                else -> tr("原书自带")
            }
            Text(book.shelfFormat() + " · " + origin, color = colors.inkSecondary, style = MaterialTheme.typography.labelMedium)
            Box(
                Modifier.testTag("cover-preview-switch").clip(RoundedCornerShape(20.dp))
                    .background(accent.copy(alpha = .105f))
                    .clickable(enabled = preview != null, role = Role.Button) { spine = !spine }
                    .heightIn(min = 40.dp).padding(horizontal = 11.dp, vertical = 6.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(if (spine) tr("2D 书卡预览") else tr("3D 书脊预览"),
                    style = MaterialTheme.typography.labelLarge, color = accent)
            }
        }
    }
}

@Composable
private fun SpinePreview(modifier: Modifier, book: Book, preview: CoverPreview) {
    val colors = wenkuColors()
    val unit = LocalDensity.current.density
    val artist = remember(colors, unit) { ShelfVolumeArtist() }
    val art = remember(book, preview, colors, unit) {
        val volume = ShelfVolume.of(0, book)
        val body = 108f * unit * volumeHeightScale(volume.id)
        ShelfVolumeArt(
            volume.id, body * .64f, body, volumeThicknessPx(volume.chapters, volume.id, unit), 0f,
            preview.spine, volumeMaterial(volume.id, volume.title.length), preview.volume,
            volume.number, volume.fileCode, volume.runs, volume.truncated, ShelfPalette(colors, unit), unit,
        )
    }
    Canvas(modifier) {
        val pose = RESTING_VOLUME_POSE.copy(
            ox = (size.width - art.thickness - art.coverWidth * RESTING_VOLUME_POSE.depthX) / 2f,
            oy = (size.height - art.body - art.coverWidth * RESTING_VOLUME_POSE.depthY) / 2f,
        )
        drawIntoCanvas { artist.draw(it.nativeCanvas, art, pose) }
    }
}
