package com.example.ui.cover

import android.content.Context
import android.graphics.drawable.BitmapDrawable
import android.net.Uri
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitHorizontalDragOrCancellation
import androidx.compose.foundation.gestures.awaitHorizontalTouchSlopOrCancellation
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsPropertyKey
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.LayoutDirection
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
import com.example.ui.feedback.LocalHapticsEnabled
import com.example.ui.favorite.asShelfBook
import com.example.ui.favorite.favoriteCoverRequest
import com.example.ui.wenku.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.roundToInt
import kotlin.math.withSign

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
internal fun rememberCoverPreview(target: CoverTarget, sources: SourceManager, format: String): CoverPreview? {
    val context = LocalContext.current
    val fonts = rememberShelfCoverFonts()
    val density = LocalDensity.current
    val dark = wenkuColors().isDark
    return key(target, sources, format) {
        val preview by produceState<CoverPreview?>(null, dark, density, fonts) {
            val book = target.displayBook()
            val fav = (target as? CoverTarget.Favorite)?.favorite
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
                val bitmap = CustomCoverEngine.load(context, candidate, CustomCoverEngine.HEIGHT / 2) ?: continue
                value = withContext(Dispatchers.Default) {
                    val front = bitmap.asImageBitmap()
                    // Use the saved crop's full 5:7 face at both ends of the morph. A 320×500
                    // shelf thumbnail would discard the left and right margins even in 2D.
                    val volume = rasterizeShelfCover(
                        BitmapDrawable(context.resources, bitmap), CustomCoverEngine.WIDTH / 2,
                        CustomCoverEngine.HEIGHT / 2,
                    ) ?: front
                    CoverPreview(candidate, front, volume, CoverAtmosphereCache.spine(volume),
                        printed = candidate === print, custom = candidate === custom)
                }
                break
            }
        }
        preview
    }
}

@Composable
internal fun BookCoverPreview(
    info: CoverInfo,
    preview: CoverPreview?,
    initialSpine: Boolean = false,
    format: String = info.target.displayBook().shelfFormat(),
) {
    val book = remember(info.target, info.chapters.size) {
        val display = info.target.displayBook()
        // Only a shelf group should replace a book's own chapter count with downloaded rows.
        if (info.target is CoverTarget.Shelf && display.isComic && info.chapters.isNotEmpty()) {
            display.copy(totalChapters = info.chapters.size)
        } else display
    }
    val colors = wenkuColors()
    val accent = MaterialTheme.colorScheme.primary
    val scope = rememberCoroutineScope()
    val motion = remember(info.target, initialSpine, scope) { CoverPreviewMotion(initialSpine, scope) }
    val reduce = rememberWenkuAccessibility().reduceMotion
    val fontScale = LocalDensity.current.fontScale
    val wash = rememberCoverAtmosphere("edit:" + book.id + ":" + book.effectiveCoverUri,
        preview?.front?.asAndroidBitmap(), accent)
    val interact = preview != null
    val haptics = LocalHapticFeedback.current
    val tactile = LocalHapticsEnabled.current
    val pick: (Boolean) -> Unit = { spine ->
        if (interact && (motion.targetSpine != spine || motion.isDragging)) {
            if (tactile) haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
            motion.settle(spine, reduce)
        }
    }
    LaunchedEffect(motion, reduce) {
        if (reduce) motion.settle(motion.targetSpine, true)
    }

    BoxWithConstraints(
        Modifier.fillMaxWidth().clip(PaperCrystal.Panel).background(colors.raised)
            .coverWash(wash, .10f).crystalRim(PaperCrystal.Panel).padding(14.dp),
    ) {
        // The shape stays 108×140; make room for both full labels rather than truncating
        // them beside the art on small phones, split-screen and large text.
        val stacked = maxWidth < 278.dp || (fontScale > 1.22f && maxWidth < 385.dp)
        val stage: @Composable () -> Unit = {
            CoverPreviewStage(book, preview, wash, motion, reduce, tactile, onToggle = { pick(!motion.targetSpine) })
        }
        val details: @Composable (Modifier) -> Unit = { modifier ->
            Column(modifier, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(book.title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold,
                    color = colors.ink, maxLines = 2, overflow = TextOverflow.Ellipsis)
                CoverPreviewOrigin(format, preview)
                CoverPreviewSelector(motion, interact, pick)
            }
        }
        if (stacked) {
            Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                stage()
                details(Modifier.fillMaxWidth())
            }
        } else {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically) {
                stage()
                details(Modifier.weight(1f))
            }
        }
    }
}

@Composable
private fun CoverPreviewOrigin(format: String, preview: CoverPreview?) {
    val colors = wenkuColors()
    val origin = when {
        preview == null -> tr("正在准备图片…")
        preview.custom -> tr("自定义封面")
        preview.printed -> tr("自动排版封面")
        else -> tr("原书自带")
    }
    Row(
        // Announce the format and origin together, also compatible with the original tests.
        Modifier.clearAndSetSemantics { text = AnnotatedString("$format · $origin") },
        horizontalArrangement = Arrangement.spacedBy(7.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            format,
            Modifier.background(colors.selection, PaperCrystal.Pill).padding(horizontal = 6.dp, vertical = 2.dp),
            color = colors.inkSecondary, style = MaterialTheme.typography.labelSmall, maxLines = 1,
        )
        if (preview?.custom == true) {
            Box(Modifier.size(5.dp).background(MaterialTheme.colorScheme.primary, PaperCrystal.Pill))
        }
        Text(origin, color = colors.inkSecondary, style = MaterialTheme.typography.labelMedium)
    }
}

@Composable
private fun CoverPreviewSelector(
    motion: CoverPreviewMotion,
    enabled: Boolean,
    onSelect: (Boolean) -> Unit,
) {
    val colors = wenkuColors()
    val largeText = LocalDensity.current.fontScale > 1.30f
    val trackHeight = if (largeText) 44.dp else 36.dp
    val spineSelected by remember(motion) { derivedStateOf { motion.fraction >= .5f } }

    Box(
        Modifier.fillMaxWidth().testTag("cover-preview-segments").selectableGroup(),
        contentAlignment = Alignment.Center,
    ) {
        BoxWithConstraints(
            Modifier.fillMaxWidth().height(trackHeight).clip(PaperCrystal.Pill)
                .background(colors.ink.copy(alpha = if (colors.isDark) .09f else .055f)).padding(3.dp),
        ) {
            val slot = maxWidth / 2f
            Box(
                Modifier.width(slot).fillMaxHeight()
                    .offset { IntOffset((slot.toPx() * motion.fraction).roundToInt(), 0) }
                    .testTag("cover-preview-thumb").shadowForPreviewThumb()
                    .background(colors.panel, PaperCrystal.Pill).crystalRim(PaperCrystal.Pill, width = .65.dp),
            )
        }
        Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(horizontal = 3.dp)) {
            listOf(false, true).forEach { spine ->
                val isSelected = spine == spineSelected
                val tint = if (isSelected) colors.ink else colors.inkSecondary
                val label = if (spine) tr("3D 书脊") else tr("2D 书卡")
                // Former one-button tag still finds the action that switches to the other mode,
                // without adding a redundant accessibility action to the segmented group.
                val legacyTag = if (spine != motion.targetSpine) Modifier.testTag("cover-preview-switch") else Modifier
                Row(
                    Modifier.weight(1f).heightIn(min = 48.dp).then(legacyTag)
                        .selectable(selected = isSelected, interactionSource = null, indication = null,
                            enabled = enabled, role = Role.Tab, onClick = { onSelect(spine) })
                        .padding(horizontal = 2.dp),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    WenkuIcon(if (spine) WenkuSymbol.Book else WenkuSymbol.Grid,
                        size = 14.dp, tint = tint, animated = false)
                    Spacer(Modifier.width(3.dp))
                    Text(label, color = tint, textAlign = TextAlign.Center,
                        fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium,
                        style = MaterialTheme.typography.labelSmall, maxLines = 2)
                }
            }
        }
    }
}

internal val CoverPreviewMorphFraction = SemanticsPropertyKey<Float>("CoverPreviewMorphFraction")

@Composable
private fun CoverPreviewStage(
    book: Book,
    preview: CoverPreview?,
    wash: Color,
    motion: CoverPreviewMotion,
    reduce: Boolean,
    tactile: Boolean,
    onToggle: () -> Unit,
) {
    val colors = wenkuColors()
    val unit = LocalDensity.current.density
    val direction = if (LocalLayoutDirection.current == LayoutDirection.Rtl) -1f else 1f
    val enabled = preview != null
    val currentTactile by rememberUpdatedState(tactile)
    val currentReduce by rememberUpdatedState(reduce)
    val haptics = LocalHapticFeedback.current
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    val pressureScale = animateFloatAsState(
        targetValue = if (!reduce && pressed && enabled) .96f else 1f,
        animationSpec = if (reduce) snap() else if (pressed) WenkuMotion.contactSpec() else WenkuMotion.settleSpec(),
        label = "cover-preview-contact",
    )
    val artist = remember(colors, unit) { ShelfVolumeArtist() }
    val art = remember(book, preview, colors, unit) {
        val volume = ShelfVolume.of(0, book)
        val body = 112f * unit * volumeHeightScale(volume.id)
        ShelfVolumeArt(
            volume.id, body * CustomCoverEngine.RATIO, body, volumeThicknessPx(volume.chapters, volume.id, unit), 0f,
            preview?.spine ?: colors.raisedHigh.toArgb(), volumeMaterial(volume.id, volume.title.length), preview?.volume,
            volume.number, volume.fileCode, volume.runs, volume.truncated, ShelfPalette(colors, unit), unit,
        )
    }
    // Preview lettering fades in with the shape instead of popping at the shared shelf's
    // width cutoff. Keep the shared painter itself and its static bookshelf unchanged.
    val geometry = remember(art) {
        ShelfVolumeArt(art.id, art.coverWidth, art.body, art.thickness, art.topInset, art.tint,
            art.material, art.cover, "", art.fileCode, art.runs, art.truncated, art.palette, art.unit)
    }
    val lettering = remember(art) { CoverPreviewLettering(art) }
    val shadows = remember(art, wash) { CoverPreviewShadows(art, wash) }
    val spine by remember(motion) { derivedStateOf { motion.fraction >= .5f } }
    val action = if (motion.targetSpine) tr("2D 书卡预览") else tr("3D 书脊预览")
    val drag = if (!enabled || reduce) Modifier else Modifier.pointerInput(motion, direction, haptics) {
        val tracker = VelocityTracker()
        try {
            awaitEachGesture {
                val travel = size.width * .76f
                val down = awaitFirstDown(requireUnconsumed = false)
                var distance = 0f
                val start = awaitHorizontalTouchSlopOrCancellation(down.id) { change, overSlop ->
                    distance = (overSlop + viewConfiguration.touchSlop.withSign(change.positionChange().x)) * direction
                    change.consume()
                } ?: return@awaitEachGesture
                motion.beginDrag()
                val tick = {
                    if (currentTactile) haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                }
                if (motion.dragBy(distance / travel)) tick()
                tracker.resetTracking()
                tracker.addPosition(down.uptimeMillis, Offset.Zero)
                tracker.addPosition(start.uptimeMillis, Offset(distance, 0f))
                var pointer = start.id
                var released = false
                while (true) {
                    val change = awaitHorizontalDragOrCancellation(pointer) ?: break
                    val dx = change.positionChange().x * direction
                    distance += dx
                    tracker.addPosition(change.uptimeMillis, Offset(distance, 0f))
                    if (!change.pressed) {
                        released = true
                        break
                    }
                    if (motion.dragBy(dx / travel)) tick()
                    pointer = change.id
                    change.consume()
                }
                if (motion.isDragging) {
                    if (released) motion.release(tracker.calculateVelocity().x / travel)
                    else motion.settle(motion.targetSpine, currentReduce)
                }
            }
        } finally {
            if (motion.isDragging) motion.settle(motion.targetSpine, currentReduce)
        }
    }
    Canvas(
        Modifier.size(108.dp, 140.dp)
            .testTag(if (spine) "cover-preview-3d" else "cover-preview-2d")
            .semantics { this[CoverPreviewMorphFraction] = motion.fraction }
            .then(drag)
            .clickable(interactionSource = interactionSource, indication = null, enabled = enabled,
                onClickLabel = action, role = Role.Button, onClick = onToggle),
    ) {
        val m = motion.fraction
        val pose = coverPreviewPose(m, size.width, size.height, art)
        val pressure = if (reduce) 1f else pressureScale.value * motion.edgeCompression
        drawIntoCanvas { target ->
            val canvas = target.nativeCanvas
            val saved = canvas.save()
            canvas.scale(pressure, pressure, size.width * .5f, size.height * .5f)
            shadows.drawBehind(canvas, pose, m)
            artist.draw(canvas, geometry, pose)
            lettering.draw(canvas, pose)
            shadows.drawFlatCrease(canvas, pose, 1f - m)
            canvas.restoreToCount(saved)
        }
    }
}

private fun Modifier.shadowForPreviewThumb(): Modifier =
    shadow(elevation = 1.dp, shape = PaperCrystal.Pill, clip = false)
