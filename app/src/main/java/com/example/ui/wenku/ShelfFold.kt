package com.example.ui.wenku

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.testTag
import com.example.data.Book
import kotlin.math.abs
import kotlin.math.roundToInt

/** Immutable, root-space capture of the *nearest copy* on the circular rail. */
internal data class ShelfFoldVolume(
    val index: Int, val distance: Float, val art: ShelfVolumeArt, val x: Float, val y: Float,
    val restLift: Float = 0f,
    val restOcclusion: Float = 0f,
    val restDim: Float = 0f,
)

/**
 * FLIP on the projected face, not on the whole lazy item (which includes its caption).
 * Flat=0 exactly reproduces the resting pose. Flat=1 is the measured, possibly selected
 * and scaled, grid face. Keep X and Y separate: each book on the rail has its own height.
 */
internal fun ShelfFoldVolume.pose(flat: Float, face: Rect, alpha: Float = 1f): ShelfVolumePose {
    val t = flat.coerceIn(0f, 1f)
    val standing = 1f - t
    val depthX = .66f + .34f * t
    val depthY = -.16f * standing
    val startX = x + art.thickness + art.coverWidth * .33f
    val startY = y + art.topInset - art.coverWidth * .08f + art.body * .5f
    val cx = startX + (face.center.x - startX) * t
    val cy = startY + (face.center.y - startY) * t
    return ShelfVolumePose(
        ox = if (t == 0f) x else cx - art.thickness * standing - art.coverWidth * depthX * .5f,
        oy = if (t == 0f) y else cy - art.topInset - art.coverWidth * depthY * .5f - art.body * .5f,
        depthX = depthX, depthY = depthY, skew = .10f * standing,
        thicknessScale = standing, detail = standing, alpha = alpha,
        scale = standing + face.width / art.coverWidth * t,
        scaleY = standing + face.height / art.body * t,
        radius = t * 6f * art.unit,
        lift = restLift * standing,
        shadowStrength = restLift * standing,
        rightOcclusion = restOcclusion * standing,
        dim = restDim * standing,
    )
}

internal class ShelfFold(initialArchive: Boolean) {
    var archive by mutableStateOf(initialArchive)
        private set
    private var startFlat = if (initialArchive) 0f else 1f
    private val targetFlat get() = if (archive) 0f else 1f
    private val visualFlat: Float
        get() = if (active) startFlat + (targetFlat - startFlat) * reflow.progress else targetFlat
    private val reflow = WenkuReflowState()
    val active get() = reflow.active
    private val grid = mutableMapOf<Int, Face>()
    var sample: (() -> List<ShelfFoldVolume>)? = null
    var acceptsInput by mutableStateOf(true)
    private var captured = emptyList<ShelfFoldVolume>()
    private var frozen = emptyMap<Int, Rect>()
    private var frozenImages = emptyMap<Int, ImageBitmap>()

    internal class Face {
        var coordinates: LayoutCoordinates? = null
        var image: ImageBitmap? = null
        fun fullBounds(): Rect? {
            val c = coordinates?.takeIf { it.isAttached && it.size.width > 0 && it.size.height > 0 } ?: return null
            val last = c.localToRoot(Offset(c.size.width.toFloat(), c.size.height.toFloat()))
            val first = c.positionInRoot()
            return Rect(first, last).takeIf { it.width > 0f && it.height > 0f && it.isFinite }
        }
    }

    @Composable
    fun face(id: Int, source: String? = null): Face {
        val node = remember(this, id, source) { Face() }
        DisposableEffect(this, id, node) {
            grid[id] = node
            onDispose { if (grid[id] === node) grid.remove(id) }
        }
        return node
    }

    fun origin(id: Int): Face? = grid[id]

    private var versions: Map<Int, String?> = emptyMap()

    fun retainVisible(sources: Map<Int, String?>) {
        if (sources === versions) return
        val previous = versions
        versions = sources
        val ids = sources.keys
        // The old image may be frozen on either side of a fold when a cover is reset.
        // End that transition instead of drawing a stale raster over the new destination.
        if (active && (captured.any { previous[it.art.id] != sources[it.art.id] } ||
                frozen.keys.any { previous[it] != sources[it] })) {
            reset()
            return
        }
        // A book can move into a protected category mid-fold even without a new lock event.
        if (captured.any { it.art.id !in ids }) captured = captured.filter { it.art.id in ids }
        if (frozen.keys.any { it !in ids }) {
            frozen = frozen.filterKeys { it in ids }
            frozenImages = frozenImages.filterKeys { it in ids }
        }
    }

    private fun reset() {
        reflow.end()
        captured = emptyList()
        frozen = emptyMap()
        frozenImages = emptyMap()
    }

    suspend fun change(
        toArchive: Boolean, reduce: Boolean, state: LazyGridState,
        scope: String, items: List<Book>, section: String, keys: (Book) -> Any,
    ) {
        if (toArchive == archive && !active) return
        val from = visualFlat
        val target = if (toArchive) 0f else 1f
        if (toArchive) {
            frozen = emptyMap()
            frozenImages = emptyMap()
        } else captured = emptyList()
        val visible = state.layoutInfo.visibleItemsInfo
        // Snapshot before exchanging lazy slots. Retain only the small near-field window;
        // the two layout registries contain attached nodes, never a screenshot of the page.
        if (!reduce && toArchive) {
            val sequence = items.take(60)
            val faces = sequence.mapNotNull { book ->
                grid[book.id]?.fullBounds()?.let { book.id to it }
            }.toMap()
            val remembered = ArchiveShelfMemory.indexFor(scope, sequence)?.let(sequence::get)
            val focus = remembered?.takeIf { it.id in faces } ?: sequence.firstOrNull { it.id in faces }
            if (focus != null) {
                ArchiveShelfMemory.remember(scope, focus.id)
                val center = sequence.indexOf(focus)
                frozen = faces.filterKeys { id ->
                    val delta = abs(sequence.indexOfFirst { it.id == id } - center)
                    minOf(delta, sequence.size - delta) <= 2
                }
                frozenImages = frozen.keys.mapNotNull { id -> grid[id]?.image?.let { id to it } }.toMap()
                // A long scrolled grid may collapse above the first visible item.
                val anchor = visible.firstOrNull { it.key == keys(focus) }
                if (anchor != null && anchor.index - center < state.firstVisibleItemIndex) {
                    state.requestScrollToItem((anchor.index - center).coerceAtLeast(0), -anchor.offset.y.coerceAtLeast(0))
                }
            }
        } else if (!reduce) {
            val rail = visible.firstOrNull { it.key == section }
            if (rail != null) {
                captured = sample?.invoke().orEmpty()
                val focus = captured.minByOrNull { abs(it.distance) }
                if (focus != null && focus.index > 0) {
                    val inset = rail.offset.y.coerceIn(0, state.layoutInfo.viewportSize.height / 2)
                    state.requestScrollToItem(rail.index + focus.index, -inset)
                }
            }
        }
        archive = toArchive
        if (reduce || items.isEmpty() || (if (archive) frozen.isEmpty() else captured.isEmpty())) {
            reset()
            return
        }
        // Always run Reflow's ease-out forwards. Reversing the clock itself would stall the
        // first half of a grid → rail turn and snap up just before landing.
        startFlat = from
        val clock = Animatable(0f)
        reflow.begin { clock.value }
        val duration = (420 * abs(from - target)).roundToInt().coerceAtLeast(80)
        try {
            clock.animateTo(1f, tween(duration, easing = LinearEasing))
        } finally {
            reset()
        }
    }

    fun destinationAlpha(): Float {
        if (!active) return 1f
        val progress = if (archive) 1f - visualFlat else visualFlat
        // Delay handing off until the two faces are nearly coincident, not halfway across the row.
        return WenkuFlightPose.smooth((progress - .955f) / .045f)
    }

    fun draw(canvas: android.graphics.Canvas, artist: ShelfVolumeArtist, liftedId: Int? = null) {
        val t = visualFlat
        val row = if (archive) sample?.invoke().orEmpty() else captured
        val ink = 1f - destinationAlpha()
        if (ink <= 0f) return
        // Mirror the rail's depth order in both directions. A centre volume is not
        // allowed to move behind its right neighbour on the first folding frame.
        var front = -1
        var fraction = 0f
        for (index in 0..row.size) {
            val foreground = index == row.size
            if (foreground && front < 0) break
            val book = row[if (foreground) front else index]
            // The drag overlay already owns this cover while unfolding from the rail.
            if (book.art.id == liftedId) continue
            if (!foreground) {
                val promotion = shelfFrontFraction(book.distance)
                if (promotion > 0f) {
                    front = index
                    fraction = promotion
                    if (promotion == 1f) continue
                }
            }
            val slotInk = if (foreground) ink * fraction else ink
            val id = book.art.id
            val face = if (archive) frozen[id] else grid[id]?.fullBounds()
            if (face == null) {
                val opacity = slotInk * (1f - WenkuFlightPose.smooth(t / .58f))
                if (opacity > .001f) artist.draw(canvas, book.art,
                    book.pose(0f, Rect.Zero, opacity))
                continue
            }
            val fallback = if (archive) frozenImages[id] else grid[id]?.image
            val art = if (book.art.cover == null && fallback != null) book.art.withCover(fallback) else book.art
            artist.draw(canvas, art, book.pose(t, face, slotInk))
        }
    }
}

internal val LocalShelfFold = staticCompositionLocalOf<ShelfFold?> { null }

@Composable
internal fun rememberShelfFold(
    archive: Boolean, locked: Boolean, reduce: Boolean, state: LazyGridState, scope: String,
    section: String, books: List<Book>, keyOf: (Book) -> Any = { it.id },
): ShelfFold {
    // Leaving a category or locking it discards all captured images in that same composition.
    val fold = remember(scope, locked) { ShelfFold(archive) }
    val sources = remember(books) { books.take(60).associateBy(Book::id, Book::effectiveCoverUri) }
    SideEffect { fold.retainVisible(sources) }
    LaunchedEffect(fold, archive, reduce) {
        fold.change(archive, reduce || locked, state, scope, books, section, keyOf)
    }
    return fold
}

internal fun Modifier.foldDestination(fold: ShelfFold) =
    graphicsLayer { alpha = fold.destinationAlpha() }

@Composable
internal fun ShelfFoldOverlay(
    fold: ShelfFold, gridOrigin: Offset, liftedId: Int? = null, gridSize: () -> androidx.compose.ui.unit.IntSize,
) {
    if (!fold.active) return
    val artist = remember(fold) { ShelfVolumeArtist() }
    val root = remember { FloatArray(2) }
    Canvas(Modifier.fillMaxSize().testTag("shelf_fold_motion").onGloballyPositioned {
        val point = it.positionInRoot()
        root[0] = point.x
        root[1] = point.y
    }) {
        val viewport = gridSize()
        drawIntoCanvas {
            val canvas = it.nativeCanvas
            val save = canvas.save()
            canvas.translate(-root[0], -root[1])
            canvas.clipRect(gridOrigin.x, gridOrigin.y, gridOrigin.x + viewport.width, gridOrigin.y + viewport.height)
            fold.draw(canvas, artist, liftedId)
            canvas.restoreToCount(save)
        }
    }
}
