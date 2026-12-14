package com.example.ui.components

import android.graphics.Paint
import android.graphics.RectF
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.isSpecified
import androidx.compose.ui.geometry.lerp
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionOnScreen
import androidx.compose.ui.unit.dp
import com.example.ui.wenku.wenkuSmooth
import kotlinx.coroutines.flow.first

// Consume the handoff once, at the sheet host. A dialog opened from that sheet
// must not reuse its overlay, clock or coordinates.
internal val LocalCatalogDialogOverlay = staticCompositionLocalOf<CatalogDialogMotion?> { null }
internal val LocalCatalogDialogFace = staticCompositionLocalOf<CatalogDialogMotion?> { null }

/** One reversible timeline. The sheet, its barrier and the floating cover read this same value. */
internal fun catalogDialogPhase(clock: Float, drag: Float, height: Float): Float {
    val pull = if (height > 0f) (drag / height).coerceIn(0f, 1f) else 0f
    return wenkuSmooth(clock.coerceIn(0f, 1f) * (1f - pull))
}

internal data class CatalogDialogFrame(val source: Rect, val detail: Rect, val phase: Float) {
    val bounds: Rect get() = lerp(source, detail, phase)
}

/**
 * Both endpoints are the actual face, not a list item or a sheet. Using screen
 * coordinates on both sides also works when the two windows have different insets.
 * Never use clipped bounds as a scale, or the old slot after scrolling/recycling.
 */
private fun LayoutCoordinates.visibleFace(sheet: Boolean = false): Rect? {
    val full = fullCoverBounds() ?: return null
    // A long drag may carry the sheet beyond its own window. Only clipping
    // inside the sheet (e.g. scrolling the synopsis) invalidates its moving face.
    val visible = if (sheet) boundsInRoot() else boundsInWindow()
    if (visible.width + 1f < full.width || visible.height + 1f < full.height) return null
    val point = positionOnScreen()
    if (!point.isSpecified || !point.x.isFinite() || !point.y.isFinite()) return null
    return Rect(point, full.size)
}

internal class CatalogDialogMotion(val token: Long?) {
    var request by mutableStateOf<CatalogFlights.Request?>(null)
        private set
    var phase by mutableStateOf<State<Float>?>(null)
    var detail: LayoutCoordinates? = null
    var overlay: LayoutCoordinates? = null
    var art: GraphicsLayer? = null

    fun claim(route: CatalogFlights.Request) {
        request = route
        val anchor = route.origin?.get() ?: return
        if (route.matches(anchor.sourceId, anchor.bookId)) anchor.motion = this
    }

    fun clear() {
        request?.origin?.get()?.let { if (it.motion === this) it.motion = null }
        request = null
    }

    fun frame(): CatalogDialogFrame? {
        val step = phase?.value ?: return null
        val route = request ?: return null
        val anchor = route.origin?.get() ?: return null
        if (anchor.motion !== this || !route.matches(anchor.sourceId, anchor.bookId) ||
            route.source.image.liveCover() == null || anchor.image.liveCover() == null) return null
        val origin = overlay?.takeIf { it.isAttached }?.positionOnScreen() ?: return null
        if (!origin.isSpecified || !origin.x.isFinite() || !origin.y.isFinite()) return null
        val start = anchor.coordinates?.visibleFace() ?: return null
        val end = detail?.visibleFace(sheet = true) ?: return null
        return CatalogDialogFrame(start.translate(-origin), end.translate(-origin), step)
    }
}

/** Register by instance: an equal ID in another source or another visible tile cannot take over. */
@Composable
internal fun Modifier.catalogOrigin(anchor: CatalogAnchor?, sourceId: String, bookId: String): Modifier {
    if (anchor == null) return this
    DisposableEffect(anchor, sourceId, bookId) {
        anchor.sourceId = sourceId
        anchor.bookId = bookId
        onDispose {
            anchor.coordinates = null
            anchor.motion = null
        }
    }
    val placed = onGloballyPositioned { anchor.coordinates = it }
    val motion = anchor.motion ?: return placed
    return placed.graphicsLayer {
        val p = motion.frame()?.phase ?: 0f
        // Restore the real card *before* removing the transparent dialog.
        alpha = 1f - wenkuSmooth((p - .015f) / .065f) * wenkuSmooth((1f - p) / .065f)
    }
}

/** Record only the single selected face in its own window. No new decode or bitmap readback. */
@Composable
internal fun Modifier.catalogDialogCover(sourceId: String, bookId: String): Modifier {
    val motion = LocalCatalogDialogFace.current ?: return this
    val route = motion.request?.takeIf { it.matches(sourceId, bookId) } ?: return this
    val layer = rememberGraphicsLayer()
    DisposableEffect(motion, layer) {
        motion.art = layer
        onDispose {
            if (motion.art === layer) {
                motion.art = null
                motion.detail = null
            }
        }
    }
    return onGloballyPositioned {
        motion.detail = it
        route.target = it.fullCoverBounds()
    }.drawWithContent {
        val p = motion.phase?.value ?: 1f
        if (p <= 0f || p >= 1f || motion.frame() == null) drawContent()
        else layer.record { this@drawWithContent.drawContent() }
    }
}

@Composable
internal fun CatalogDialogOverlay(motion: CatalogDialogMotion, phase: State<Float>) {
    val host = LocalCatalogFlights.current
    LaunchedEffect(motion, phase) {
        // Retain the public "in flight" signal only during entry. The dialog
        // keeps the live anchor, not a historical navigation snapshot.
        snapshotFlow { phase.value }.first { it >= 1f }
        motion.request?.let { host?.finish(it) }
    }
    DisposableEffect(motion, phase) {
        motion.phase = phase
        onDispose {
            motion.phase = null
            motion.overlay = null
        }
    }
    val paint = remember { Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG) }
    val clip = remember { android.graphics.Path() }
    val crop = remember { RectF() }
    Canvas(Modifier.fillMaxSize().onGloballyPositioned { motion.overlay = it }) {
        val p = phase.value
        if (p <= 0f || p >= 1f) return@Canvas
        val frame = motion.frame() ?: return@Canvas
        val rect = frame.bounds
        val bitmap = motion.request?.source?.image.liveCover()?.asAndroidBitmap() ?: return@Canvas
        val face = motion.art?.takeIf { it.size.width > 0 && it.size.height > 0 }
        // Blend to the real detail display list (including its border and spine).
        // On the way home the blend runs in reverse, so a changed edition or
        // different crop never pops into place on the final frame.
        val reveal = if (face != null) wenkuSmooth((p - .36f) / .48f) else 0f
        if (reveal < 1f) drawIntoCanvas {
            val canvas = it.nativeCanvas
            val saved = canvas.save()
            try {
                val radius = 6.dp.toPx()
                clip.rewind()
                clip.addRoundRect(rect.left, rect.top, rect.right, rect.bottom, radius, radius,
                    android.graphics.Path.Direction.CW)
                canvas.clipPath(clip)
                val scale = maxOf(rect.width / bitmap.width, rect.height / bitmap.height)
                val halfW = bitmap.width * scale * .5f
                val halfH = bitmap.height * scale * .5f
                crop.set(rect.center.x - halfW, rect.center.y - halfH, rect.center.x + halfW, rect.center.y + halfH)
                paint.alpha = (255f * wenkuSmooth(p / .015f)).toInt()
                canvas.drawBitmap(bitmap, null, crop, paint)
            } finally {
                canvas.restoreToCount(saved)
            }
        }
        if (face != null && reveal > 0f) {
            face.alpha = reveal
            withTransform({
                translate(rect.left, rect.top)
                scale(rect.width / face.size.width, rect.height / face.size.height, pivot = Offset.Zero)
            }) { drawLayer(face) }
        }
    }
}
