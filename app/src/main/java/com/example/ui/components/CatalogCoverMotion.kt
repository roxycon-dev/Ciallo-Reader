package com.example.ui.components

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.isSpecified
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.layout.positionOnScreen
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.example.ui.wenku.*
import kotlinx.coroutines.delay

/** Coordinates stay with the visible card; only the tapped face is retained across navigation. */
internal class CatalogAnchor {
    var coordinates: LayoutCoordinates? = null
    var image: ImageBitmap? = null
}

internal fun LayoutCoordinates.fullCoverBounds(): Rect? {
    if (!isAttached || size.width <= 0 || size.height <= 0) return null
    val a = positionInRoot()
    val b = localToRoot(Offset(size.width.toFloat(), size.height.toFloat()))
    return Rect(a, b).takeIf { it.isFinite && it.width > 0 && it.height > 0 }
}

internal fun ImageBitmap?.liveCover() = this?.takeUnless { it.asAndroidBitmap().isRecycled }

internal class CatalogFlights {
    class Request(
        val token: Long, val sourceId: String, val bookId: String,
        val source: WenkuCoverSource, val volume: ShelfFoldVolume? = null,
        val returning: Boolean = false,
    ) {
        var target by mutableStateOf<Rect?>(null)
        var dialog by mutableStateOf(false)
        fun matches(source: String, id: String) = source == sourceId && id == bookId
    }

    var request by mutableStateOf<Request?>(null)
        private set
    private var serial = 0L
    var generation = 0L
        private set
    // Bounded history handles detail → search → another detail without mixing equal IDs across sources.
    private val history = linkedMapOf<Long, Request>()
    var gallery by mutableStateOf<GalleryFlight?>(null)
        private set
    var viewport: IntSize = IntSize.Zero
        private set
    var rootOnScreen = Offset.Zero

    fun resize(size: IntSize) {
        if (viewport != IntSize.Zero && viewport != size) reset()
        viewport = size
    }

    fun launch(sourceId: String, bookId: String, anchor: CatalogAnchor) =
        launch(sourceId, bookId, anchor.coordinates?.fullCoverBounds(), anchor.image)

    fun launch(
        sourceId: String, bookId: String, bounds: Rect?, image: ImageBitmap?, volume: ShelfFoldVolume? = null,
    ) {
        request = null
        if (bounds == null || !bounds.isFinite || bounds.width <= 0 || bounds.height <= 0) return
        val pixels = image.liveCover() ?: return
        if (sourceId.isBlank() || bookId.isBlank()) return
        WenkuVolumeFlightBridge.cancel()
        WenkuFlightBridge.cancel()
        request = Request(++serial, sourceId, bookId, WenkuCoverSource(bounds, pixels, 6.dp), volume)
    }

    fun finish(current: Request) {
        if (request !== current) return
        if (!current.returning && current.target != null) {
            history[current.token] = current
            while (history.size > 3) history.remove(history.keys.first())
        }
        request = null
    }

    fun canReturn(sourceId: String, bookId: String, token: Long): Boolean =
        (request?.takeIf { it.token == token } ?: history[token])?.let {
            !it.returning && it.matches(sourceId, bookId) && it.target != null
        } == true

    fun reverse(sourceId: String, bookId: String, token: Long?): Boolean {
        if (token == null) return false
        val previous = request?.takeIf { it.token == token } ?: history[token] ?: return false
        if (previous.returning || !previous.matches(sourceId, bookId)) return false
        history.remove(token)
        val target = previous.target
        if (target == null || previous.source.image.liveCover() == null) {
            if (request === previous) request = null
            return false
        }
        request = Request(token, sourceId, bookId, previous.source, previous.volume, returning = true)
            .apply { this.target = target }
        return true
    }

    fun discard(token: Long?) {
        if (token == null) return
        history.remove(token)
        if (request?.token == token) request = null
    }

    fun releaseDialog(token: Long?) {
        // An external navigation can remove the dialog without invoking its dismissal callback.
        // A committed reverse flight, however, belongs to the activity and must outlive the dialog.
        if (request?.let { it.token == token && it.returning } != true) discard(token)
    }

    fun startGallery(url: String, source: String, id: String, anchor: CatalogAnchor) {
        gallery = null
        val bounds = anchor.coordinates?.fullCoverBounds() ?: return
        val image = anchor.image.liveCover() ?: return
        // A fast tap on the hero completes its incoming flight before starting a new clock.
        request?.let(::finish)
        gallery = GalleryFlight(url, source, id, WenkuCoverSource(bounds, image, 6.dp))
    }

    fun discardGallery(flight: GalleryFlight) {
        if (gallery === flight) gallery = null
    }

    fun finishGallery(flight: GalleryFlight) {
        if (gallery !== flight) return
        if (flight.returning) gallery = null else flight.moving = false
    }

    fun reset() {
        generation++
        request = null
        gallery = null
        history.clear()
    }
}

internal class GalleryFlight(
    val url: String, val sourceId: String, val bookId: String, val source: WenkuCoverSource,
) {
    var moving by mutableStateOf(true)
    var returning by mutableStateOf(false)
    var target by mutableStateOf<Rect?>(null)
    var image = source.image
    var velocity = 0f
    var progress = 0f
    var targetRadius = 0.dp

    fun beginReturn(): Boolean {
        val face = target ?: return false
        if (returning || image.liveCover() == null) return false
        if (moving) {
            // Back was pressed during expansion. Reverse from the drawn frame, not a new full image.
            target = androidx.compose.ui.geometry.lerp(source.bounds, face, progress)
            targetRadius = WenkuFlightPose.cornerRadius(source.cornerRadius.value, 0f, progress, true).dp
        }
        returning = true
        moving = true
        return true
    }
}

internal val LocalCatalogFlights = staticCompositionLocalOf<CatalogFlights?> { null }

// Consumed once by *that* novel-detail window. Nested unrelated sheets get a null provider.
internal val LocalCatalogDialogOverlay = staticCompositionLocalOf<(@Composable () -> Unit)?> { null }

internal fun clearCoverFlights(host: CatalogFlights?) {
    host?.reset()
    WenkuVolumeFlightBridge.cancel()
    WenkuFlightBridge.cancel()
    WenkuCoverSnapshots.clear()
    WenkuFlightSources.clear()
}

@Composable
internal fun CatalogCoverHost(content: @Composable () -> Unit) {
    val host = remember { CatalogFlights() }
    val reduced = rememberWenkuAccessibility().reduceMotion
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle, host) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP) clearCoverFlights(host)
        }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer); clearCoverFlights(host) }
    }
    Box(Modifier.fillMaxSize().onGloballyPositioned {
        val origin = it.positionOnScreen()
        if (origin.isSpecified && origin.x.isFinite() && origin.y.isFinite()) host.rootOnScreen = origin
        host.resize(it.size)
    }) {
        CompositionLocalProvider(LocalCatalogFlights provides if (reduced) null else host, content = content)
        if (!reduced) {
            val route = host.request
            LaunchedEffect(route) {
                if (route != null) {
                    delay(1200)
                    if (route.target == null) host.finish(route)
                }
            }
            if (route != null && !route.dialog) CatalogOverlay(host, route)
            host.gallery?.takeIf { it.moving }?.let { GalleryOverlay(host, it) }
        } else LaunchedEffect(host) { host.reset() }
    }
}

@Composable
internal fun CatalogDialogOverlay(host: CatalogFlights?, token: Long?) {
    val request = host?.request ?: return
    if (request.token != token || !request.dialog) return
    var offset by remember(request) { mutableStateOf(Offset.Zero) }
    Box(Modifier.fillMaxSize().onGloballyPositioned {
        val origin = it.positionOnScreen()
        if (origin.isSpecified && origin.x.isFinite() && origin.y.isFinite()) offset = host.rootOnScreen - origin
    }) { CatalogOverlay(host, request, offset) }
}

@Composable
private fun CatalogOverlay(host: CatalogFlights, request: CatalogFlights.Request, offset: Offset = Offset.Zero) {
    val target = request.target ?: return
    key(request) {
        val volume = request.volume
        if (volume != null) {
            val flat = remember { Animatable(if (request.returning) 1f else 0f) }
            val artist = remember { ShelfVolumeArtist() }
            LaunchedEffect(Unit) {
                flat.animateTo(if (request.returning) 0f else 1f, spring(dampingRatio = .94f, stiffness = 220f))
                host.finish(request)
            }
            Canvas(Modifier.fillMaxSize()) {
                drawIntoCanvas {
                    artist.draw(it.nativeCanvas, volume.art, volume.pose(flat.value, target))
                }
            }
        } else WenkuCoverFlight(
            visible = true,
            source = request.source.copy(bounds = if (request.dialog) request.source.bounds.translate(offset) else request.source.bounds),
            target = WenkuCoverTarget(target.translate(offset), request.source.image, 6.dp),
            departing = !request.returning, seamless = true, coverOnly = true,
            onFinished = { host.finish(request) }
        )
    }
}

@Composable
private fun GalleryOverlay(host: CatalogFlights, flight: GalleryFlight) {
    val target = flight.target
    LaunchedEffect(flight, target == null) {
        if (target == null) {
            delay(1200)
            host.discardGallery(flight)
        }
    }
    if (target == null) return
    key(flight, flight.returning) {
        WenkuCoverFlight(
            visible = true, source = flight.source.copy(image = flight.image),
            target = WenkuCoverTarget(target, flight.image, flight.targetRadius),
            departing = !flight.returning, seamless = true, coverOnly = true,
            directScale = true, initialVelocity = flight.velocity,
            onCoverProgress = { flight.progress = it },
            onFinished = { host.finishGallery(flight) }
        )
    }
}

/** Register the face itself, not its metadata. Avoid a second stationary copy under the moving one. */
@Composable
internal fun Modifier.catalogCoverMotion(
    sourceId: String, bookId: String, anchor: CatalogAnchor? = null, dialog: Boolean = false,
): Modifier {
    val host = LocalCatalogFlights.current ?: return this
    return onGloballyPositioned { node ->
        anchor?.coordinates = node
        val current = host.request ?: return@onGloballyPositioned
        if (!current.returning && current.matches(sourceId, bookId)) {
            current.dialog = dialog
            node.fullCoverBounds()?.let {
                val point = if (dialog) node.positionOnScreen() else Offset.Zero
                current.target = if (dialog && point.isSpecified && point.x.isFinite() && point.y.isFinite()) {
                    it.translate(point - host.rootOnScreen - it.topLeft)
                } else it
            }
        }
    }.drawWithContent {
        val incoming = host.request
        val returningGallery = host.gallery
        val moving = incoming != null && incoming.matches(sourceId, bookId) &&
            incoming.target != null && !incoming.returning && incoming.dialog == dialog
        val closing = returningGallery != null && returningGallery.returning &&
            returningGallery.sourceId == sourceId && returningGallery.bookId == bookId
        if (!moving && !closing) drawContent()
    }
}
