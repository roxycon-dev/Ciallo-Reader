package com.example.ui.comic

import android.graphics.Bitmap
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import com.example.ui.components.CrystalTrack
import com.example.ui.feedback.LocalReduceMotion
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.absoluteOffset
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.ui.components.LocalRenderQuality
import com.example.ui.design.DesignTokens
import com.example.ui.design.ReadingPalette
import com.example.ui.wenku.PaperCrystal
import com.example.ui.wenku.rememberCoverAtmosphere
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlin.math.roundToInt

internal fun ComicReaderConfig.reversesScrubber(): Boolean =
    direction == ComicDirection.RTL && mode != ComicMode.WEBTOON && mode != ComicMode.CONTINUOUS

internal fun Modifier.cinemaCapsule(rim: Color): Modifier =
    clip(PaperCrystal.Floating).background(ReadingPalette.ChromeSurface).border(.7.dp, rim, PaperCrystal.Floating)

internal fun cinemaRim(tint: Color = PaperCrystal.WarmWhite): Color =
    lerp(PaperCrystal.WarmWhite, tint, .18f).copy(alpha = .32f)

/** No decode, bitmap copy or extra observer on hidden or low-quality controls. */
@Composable
internal fun rememberCinemaRim(
    visible: Boolean, loader: ComicPageLoader, slot: ComicSlot?, config: ComicReaderConfig,
    state: ComicBookState, book: String, chapter: String, chapterIndex: Int,
): Color {
    if (!visible || slot == null || !LocalRenderQuality.current.enhancedMotion) return cinemaRim()
    val epoch by loader.previewEpoch.collectAsStateWithLifecycle()
    val pageKey = slotCacheKey(slot, config, state)
    val bitmap = remember(loader, pageKey, epoch) {
        loader.peekProcessed(pageKey) ?: loader.peekReadingPreview(pageKey) ?: loader.peekThumb(slot.ref)
    }
    // A chapter number, including -1 for local books, is not a page identity.
    val source = "comic|${book.length}:$book|$chapterIndex|${chapter.length}:$chapter|$pageKey"
    return cinemaRim(rememberCoverAtmosphere(source, bitmap, PaperCrystal.WarmWhite))
}

/** Slots in physical left-to-right order, keeping the original reading-order anchor for fallback. */
internal data class ComicFilmWindow(
    val left: ComicSlot?, val center: List<ComicSlot>, val right: ComicSlot?, val spread: ComicSpread,
    val leading: List<ComicSlot> = emptyList(), val trailing: List<ComicSlot> = emptyList(),
)

internal fun comicFilmWindow(
    index: Int, count: Int, reverse: Boolean, spreadAt: (Int) -> ComicSpread?,
): ComicFilmWindow? = comicFilmWindow(index, count, reverse, false, spreadAt)

internal fun comicFilmWindow(
    index: Int, count: Int, reverse: Boolean, expanded: Boolean, spreadAt: (Int) -> ComicSpread?,
): ComicFilmWindow? {
    if (index !in 0 until count) return null
    val selected = spreadAt(index)?.takeIf { it.slots.isNotEmpty() } ?: return null
    val previous = if (index > 0) spreadAt(index - 1)?.slots?.lastOrNull() else null
    val next = if (index < count - 1) spreadAt(index + 1)?.slots?.firstOrNull() else null
    val (before, after) = if (expanded) {
        val start = (index - 2).coerceIn(0, (count - 5).coerceAtLeast(0))
        ((start until index).mapNotNull { spreadAt(it)?.slots?.lastOrNull() }) to
            ((index + 1 until minOf(start + 5, count)).mapNotNull { spreadAt(it)?.slots?.firstOrNull() })
    } else emptyList<ComicSlot>() to emptyList()
    return if (reverse) ComicFilmWindow(next, selected.slots.asReversed(), previous, selected,
        after.asReversed(), before.asReversed())
        else ComicFilmWindow(previous, selected.slots, next, selected, before, after)
}

internal fun ComicSpread.filmLabel(): String {
    val start = slots.firstOrNull() ?: return "0 / 0"
    val number = start.rawIndex + 1
    val end = slots.last().rawIndex + 1
    return when {
        number != end -> "第 $number–$end 页"
        start.slice != null -> "第 $number 页 · ${start.slice.index + 1}/${start.slice.count}"
        !isDouble && start.half != ComicSplitHalf.FULL ->
            "第 $number 页 · " + if (start.half == ComicSplitHalf.LEFT) "左" else "右"
        else -> "第 $number 页"
    }
}

/** Keep the old selected thumbnail request. Extra decodes are local and explicitly prefetchable. */
internal fun canLoadFilmThumbnail(slot: ComicSlot, primary: ComicSlot, enhanced: Boolean, preload: Int): Boolean =
    slot == primary || (enhanced && slot.ref is ComicPageRef.Local && preload != 0 && slot.ref != primary.ref)

private data class FilmImage(val bitmap: Bitmap, val raw: Boolean)

@Composable
private fun filmImage(
    slot: ComicSlot, primary: ComicSlot, loader: ComicPageLoader, config: ComicReaderConfig,
    state: ComicBookState, enhanced: Boolean, epoch: Long,
): FilmImage? {
    val pageKey = slotCacheKey(slot, config, state)
    val processed = if (enhanced) remember(loader, pageKey, epoch) {
        loader.peekProcessed(pageKey) ?: loader.peekReadingPreview(pageKey)
    } else null
    if (processed != null && !processed.isRecycled) return FilmImage(processed, raw = false)
    loader.peekThumb(slot.ref)?.let { return FilmImage(it, raw = true) }
    if (!canLoadFilmThumbnail(slot, primary, enhanced, config.imagePreloadCount)) return null
    // Key the state itself: the previous page must never flash in a newly selected frame.
    val bitmap = key(loader, slot.ref, slot == primary) {
        val thumb by produceState<Bitmap?>(null) {
            delay(if (slot == primary) 36L else 110L)
            value = try {
                loader.loadThumb(slot.ref)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                null // A missing page leaves the number visible, not a permanent spinner.
            }
        }
        thumb
    }
    return bitmap?.takeUnless { it.isRecycled }?.let { FilmImage(it, raw = true) }
}

/** A cached processed half is already cropped/rotated. Raw thumbnails need both operations. */
internal fun comicFilmRegion(
    slot: ComicSlot, width: Int, height: Int, raw: Boolean, rotation: Int, split: Float,
): IntRect {
    var left = 0
    var right = width
    if (raw && width > 1 && slot.half != ComicSplitHalf.FULL) {
        val seam = (width * split).roundToInt().coerceIn(1, width - 1)
        if (slot.half == ComicSplitHalf.LEFT) right = seam else left = seam
    }
    val slice = slot.slice ?: return IntRect(left, 0, right, height)
    val angle = if (raw) rotation else 0
    val size = if (angle % 180 != 0) right - left else height
    val start = slice.start(size)
    val end = slice.end(size)
    return when (angle) {
        90 -> IntRect(left + start, 0, left + end, height)
        180 -> IntRect(left, height - end, right, height - start)
        270 -> IntRect(right - end, 0, right - start, height)
        else -> IntRect(left, start, right, end)
    }
}

/** Centre pages fit. Neighbours expose only the edge next to the selected spread. */
private fun Modifier.filmPrint(
    slot: ComicSlot, image: FilmImage, rotation: Int, split: Float, edge: Int,
): Modifier = drawWithCache {
    val bitmap = image.bitmap.asImageBitmap()
    val angle = if (image.raw) rotation else 0
    val crop = comicFilmRegion(slot, bitmap.width, bitmap.height, image.raw, angle, split)
    val rotated = angle % 180 != 0
    val width = if (rotated) crop.height else crop.width
    val height = if (rotated) crop.width else crop.height
    val scale = if (edge == 0) minOf(size.width / width, size.height / height)
        else maxOf(size.width / width, size.height / height)
    val cx = when (edge) {
        -1 -> size.width - width * scale / 2
        1 -> width * scale / 2
        else -> size.width / 2
    }
    val pivot = Offset(cx, size.height / 2)
    val destination = IntSize((crop.width * scale).roundToInt().coerceAtLeast(1),
        (crop.height * scale).roundToInt().coerceAtLeast(1))
    val origin = IntOffset((cx - destination.width / 2f).roundToInt(),
        (pivot.y - destination.height / 2f).roundToInt())
    onDrawBehind {
        if (!image.bitmap.isRecycled) {
            rotate(angle.toFloat(), pivot) {
                drawImage(bitmap, srcOffset = crop.topLeft, srcSize = crop.size,
                    dstOffset = origin, dstSize = destination)
            }
            if (edge != 0) drawRect(PaperCrystal.Cinema.copy(alpha = .35f))
        }
    }
}

/** Observe the physical strip, not the slider's quantized page callbacks. This
 * observer never consumes input or commits a seek. CrystalTrack is also used by
 * the slider, so the film originates at the very same thumb in either direction. */
internal class ComicFilmTravel {
    var x by mutableFloatStateOf(Float.NaN)
    var delta by mutableFloatStateOf(0f)
    var left = 0f
    var rootCenter = 0f
    var rootBottom = Float.NaN
    var trackCenterY = Float.NaN
}

@Composable
internal fun Modifier.filmTrack(travel: ComicFilmTravel?, start: Float, reverse: Boolean): Modifier {
    if (travel == null) return this
    val value by rememberUpdatedState(start)
    return onGloballyPositioned {
        val origin = it.positionInRoot()
        travel.left = origin.x
        travel.trackCenterY = origin.y + it.size.height / 2f
    }
        .pointerInput(travel, reverse) {
            awaitEachGesture {
                val down = awaitFirstDown(false, PointerEventPass.Initial)
                val track = CrystalTrack(size.width.toFloat(), density, reverse)
                val initial = value
                val x0 = down.position.x
                val grab = track.onThumb(x0, initial)
                travel.delta = 0f
                travel.x = travel.left + track.x(initial)
                while (true) {
                    val event = awaitPointerEvent(PointerEventPass.Initial)
                    val change = event.changes.singleOrNull()?.takeIf { it.id == down.id } ?: break
                    val dx = change.position.x - x0
                    val raw = if (grab) initial + track.delta(dx) else track.raw(change.position.x)
                    travel.x = travel.left + track.x(raw.coerceIn(0f, 1f))
                    travel.delta = dx
                    if (!change.pressed) break
                }
            }
        }
}

internal fun comicFilmPhase(distance: Float, step: Float): Float =
    if (distance.isFinite() && step > 0f && step.isFinite()) ((distance % step) + step) % step else 0f

internal fun comicFilmLift(position: Float): Float {
    val x = position.coerceIn(-1f, 1f)
    return 1f - x * x
}

private fun Modifier.filmPerforations(phase: () -> Float): Modifier = drawWithCache {
    val path = Path()
    val step = 9.dp.toPx()
    val inset = 8.dp.toPx()
    val count = ((size.width - inset * 2f) / step).toInt().coerceAtLeast(1)
    val radius = CornerRadius(.6.dp.toPx())
    repeat(count + 3) { i ->
        val x = inset + (i - .5f) * step
        val half = 1.8.dp.toPx()
        val y = 4.dp.toPx()
        path.addRoundRect(RoundRect(x - half, y, x + half, y + 2.dp.toPx(), radius))
        path.addRoundRect(RoundRect(x - half, size.height - y - 2.dp.toPx(), x + half, size.height - y, radius))
    }
    val tint = PaperCrystal.WarmWhite.copy(alpha = .32f)
    onDrawBehind {
        clipRect(left = inset, right = size.width - inset) {
            translate(left = comicFilmPhase(phase(), step)) { drawPath(path, tint) }
        }
    }
}

@Composable
internal fun ComicFilmStrip(
    film: ComicFilmWindow, loader: ComicPageLoader, config: ComicReaderConfig, state: ComicBookState,
    rim: Color, bottomBarPx: Int, reverse: Boolean, fraction: () -> Float, modifier: Modifier = Modifier,
    travel: ComicFilmTravel? = null, active: Boolean = true, expanded: Boolean = false,
) {
    val enhanced = LocalRenderQuality.current.enhancedMotion
    val animate = enhanced && !LocalReduceMotion.current
    val reveal = remember(animate) { Animatable(if (animate) 0f else 1f) }
    LaunchedEffect(active, animate) {
        if (!animate) return@LaunchedEffect
        if (active) reveal.animateTo(1f, spring(dampingRatio = .72f, stiffness = 460f))
        else reveal.animateTo(0f, tween(105))
    }
    if (!active && (!animate || reveal.value <= 0f)) return
    val primary = film.spread.slots.first()
    val density = LocalDensity.current
    val bottom = with(density) { bottomBarPx.toDp() + 9.dp }
    val caption = with(density) { 18.sp.toDp() }
    BoxWithConstraints(
        modifier.widthIn(max = if (expanded) 820.dp else 480.dp).fillMaxSize().padding(horizontal = 8.dp),
        contentAlignment = Alignment.BottomCenter,
    ) {
        val height = minOf(128.dp, maxHeight - bottom - caption - 26.dp)
        if (height < 34.dp || maxWidth < 84.dp) return@BoxWithConstraints // HUD still shows page and percent
        val side = if (enhanced) minOf(23.dp, maxWidth * .13f) else 0.dp
        val wide = enhanced && film.center.size > 1
        val target = minOf(if (wide) 176.dp else 96.dp, maxWidth - side * 2 - 24.dp)
        val centerWidth = if (animate) animateDpAsState(target,
            spring(dampingRatio = .94f, stiffness = 510f), label = "filmGate").value
            .coerceIn(1.dp, maxWidth - side * 2 - 24.dp) else target
        val neighborCount = film.leading.size + film.trailing.size
        val neighborWidth = if (expanded && neighborCount > 0)
            minOf(88.dp, ((maxWidth - centerWidth - 24.dp) / neighborCount - 4.dp).coerceAtLeast(1.dp))
            else side
        val width = if (expanded) centerWidth + (neighborWidth + 4.dp) * neighborCount + 16.dp
            else centerWidth + side * 2 + 24.dp
        val runway = maxWidth - width
        fun roll() = if (animate) travel?.delta ?: 0f else 0f
        val epoch = if (enhanced) loader.previewEpoch.collectAsStateWithLifecycle().value else 0L
        // Override only physical page placement; app language must not mirror it a second time.
        CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
            Column(
                Modifier.padding(bottom = bottom)
                    .absoluteOffset {
                        val f = fraction().coerceIn(0f, 1f)
                        val limit = runway.toPx() / 2f
                        val actual = if (travel != null && travel.x.isFinite()) travel.x - travel.rootCenter
                            else runway.toPx() * ((if (reverse) 1f - f else f) - .5f)
                        IntOffset(actual.coerceIn(-limit, limit).roundToInt(), 0)
                    }
                    .graphicsLayer {
                        val open = reveal.value.coerceIn(0f, 1.08f)
                        transformOrigin = TransformOrigin(.5f, 1f)
                        alpha = (open * 2f).coerceIn(0f, 1f)
                        scaleX = .22f + open * .78f
                        scaleY = .025f + open * .975f
                        // The controls move with insets, chapter buttons and font
                        // scale. Retract into the actual thumb, even at either end
                        // where the fully opened strip has to be clamped inward.
                        if (travel != null) {
                            val offset = travel.x - travel.rootCenter
                            val limit = runway.toPx() / 2f
                            val drop = travel.trackCenterY - (travel.rootBottom - bottom.toPx())
                            translationX = if (offset.isFinite())
                                (offset - offset.coerceIn(-limit, limit)) * (1f - open) else 0f
                            translationY = if (drop.isFinite()) drop * (1f - open) else 0f
                        }
                    }
                    .clearAndSetSemantics {} // the slider speaks the selected page/range
                    .clip(PaperCrystal.Panel).background(PaperCrystal.Cinema)
                    .border(.7.dp, rim, PaperCrystal.Panel).filmPerforations { roll() }
                    .padding(horizontal = 8.dp, vertical = 10.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Row(
                    Modifier.size(width - 16.dp, height), horizontalArrangement = Arrangement.spacedBy(4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    @Composable fun print(slot: ComicSlot?, edge: Int, modifier: Modifier) {
                        val image = slot?.let { filmImage(it, primary, loader, config, state, enhanced, epoch) }
                        if (slot == null) return Spacer(modifier)
                        val rotation = ((config.bookRotation + (state.pageRotations[slot.ref.id] ?: 0)) % 360 + 360) % 360
                        val split = effectiveSplitPosition(config, loader.sizes.value[slot.ref.id]?.gutterPos)
                        val paint = if (image == null) Modifier else Modifier.filmPrint(slot, image, rotation, split, edge)
                        Box(
                            modifier.then(if (edge == 0 || !animate) Modifier else Modifier.graphicsLayer {
                                val bias = (roll() / 120.dp.toPx()).coerceIn(-1f, 1f)
                                val lift = comicFilmLift(edge * .66f + bias * .27f)
                                scaleX = 1f + .05f * lift
                                scaleY = scaleX
                                translationY = -2.5.dp.toPx() * lift
                            }).clip(PaperCrystal.Small).background(ReadingPalette.InputStroke).then(paint),
                            contentAlignment = Alignment.Center,
                        ) {
                            if (image == null) Text((slot.rawIndex + 1).toString(), color = TextSecondary,
                                fontSize = DesignTokens.TypeCaptionSmall, maxLines = 1)
                        }
                    }
                    if (expanded) film.leading.forEach { print(it, 0, Modifier.size(neighborWidth, height * .88f)) }
                    else if (enhanced) print(film.left, -1, Modifier.size(side, height * .88f))
                    Row(
                        Modifier.size(if (enhanced || expanded) centerWidth else centerWidth + 8.dp, height)
                            .clip(PaperCrystal.Small).border(.7.dp, rim, PaperCrystal.Small),
                    ) {
                        if (wide) {
                            for (slot in film.center) print(slot, 0, Modifier.weight(1f).height(height))
                        } else print(primary, 0, Modifier.fillMaxSize())
                    }
                    if (expanded) film.trailing.forEach { print(it, 0, Modifier.size(neighborWidth, height * .88f)) }
                    else if (enhanced) print(film.right, 1, Modifier.size(side, height * .88f))
                }
                Text(film.spread.filmLabel(), Modifier.height(caption), color = TextPrimary,
                    fontSize = DesignTokens.TypeCaptionSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}
