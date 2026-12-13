package com.example.ui.components

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.unit.dp
import com.example.ui.wenku.WenkuCoverFlight
import com.example.ui.wenku.WenkuCoverSource
import com.example.ui.wenku.WenkuCoverTarget
import com.example.ui.wenku.rememberWenkuAccessibility
import kotlinx.coroutines.delay

// Ownership is scoped to this NavHost, not a singleton. Only the tapped cover is kept,
// and only until the matching detail image arrives (or the launch times out).
internal class CatalogAnchor {
    var coordinates: LayoutCoordinates? = null
    var image: ImageBitmap? = null
}

private fun LayoutCoordinates.fullBounds() =
    Rect(positionInRoot(), Size(size.width.toFloat(), size.height.toFloat()))

internal class CatalogFlights {
    class Request(val sourceId: String, val bookId: String, val source: WenkuCoverSource) {
        var target by mutableStateOf<Rect?>(null)
    }
    var request by mutableStateOf<Request?>(null)
        private set

    fun launch(sourceId: String, bookId: String, anchor: CatalogAnchor) {
        request = null
        val image = anchor.image ?: return
        val origin = anchor.coordinates?.takeIf { it.isAttached }?.fullBounds() ?: return
        if (origin.width > 0 && origin.height > 0)
            request = Request(sourceId, bookId, WenkuCoverSource(origin, image, 14.dp))
    }

    fun finish(current: Request) {
        if (request === current) request = null
    }
}

internal val LocalCatalogFlights = staticCompositionLocalOf<CatalogFlights?> { null }

@Composable
internal fun CatalogCoverHost(content: @Composable () -> Unit) {
    val host = remember { CatalogFlights() }
    val reduced = rememberWenkuAccessibility().reduceMotion
    Box(Modifier.fillMaxSize()) {
        CompositionLocalProvider(LocalCatalogFlights provides if (reduced) null else host, content = content)
        if (!reduced) CatalogOverlay(host)
        else SideEffect { host.request?.let(host::finish) }
    }
}

@Composable
private fun CatalogOverlay(host: CatalogFlights) {
    val request = host.request ?: return
    key(request) {
        val target = request.target
        LaunchedEffect(target) {
            if (target == null) {
                delay(750)
                host.finish(request)
            }
        }
        if (target != null) WenkuCoverFlight(
            visible = true, source = request.source,
            target = WenkuCoverTarget(target, request.source.image, 10.dp),
            departing = true, seamless = true, coverOnly = true,
            onFinished = { host.finish(request) }
        )
    }
}

@Composable
internal fun Modifier.catalogCoverMotion(sourceId: String, bookId: String): Modifier {
    val host = LocalCatalogFlights.current ?: return this
    DisposableEffect(host, sourceId, bookId) {
        onDispose {
            host.request?.takeIf { it.sourceId == sourceId && it.bookId == bookId }?.let(host::finish)
        }
    }
    return onGloballyPositioned { node ->
        val current = host.request ?: return@onGloballyPositioned
        if (current.sourceId == sourceId && current.bookId == bookId && current.target == null &&
            node.isAttached && node.size.width > 0 && node.size.height > 0) current.target = node.fullBounds()
    }
}
