package com.example.ui.theme

import android.os.Build
import android.os.SystemClock
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.tween
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.isSpecified
import androidx.compose.ui.graphics.ClipOp
import androidx.compose.ui.graphics.GraphicsContext
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalGraphicsContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.example.ui.components.LocalRenderQuality
import com.example.ui.wenku.rememberWenkuAccessibility
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.hypot
import kotlin.math.max

internal val LocalThemeReveal = staticCompositionLocalOf<ThemeReveal?> { null }

/** Measure only actual palette and night-mode controls, not general application touches. */
internal class ThemeOrigin(private val reveal: ThemeReveal?) {
    private var bounds: LayoutCoordinates? = null
    private var lastDown = Offset.Unspecified
    private var downAt = 0L
    val modifier = Modifier.onGloballyPositioned { bounds = it }
        .pointerInput(this) {
            awaitEachGesture {
                val event = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                lastDown = event.position
                downAt = SystemClock.uptimeMillis()
            }
        }

    fun change(contract: Boolean = false, apply: () -> Unit) {
        val local = bounds?.takeIf { it.isAttached }
        if (local == null || reveal == null) {
            apply()
            return
        }
        val point = if (lastDown.isSpecified && SystemClock.uptimeMillis() - downAt in 0L..900L)
            lastDown else Offset(local.size.width * .5f, local.size.height * .5f)
        lastDown = Offset.Unspecified
        reveal.change(local.localToRoot(point), contract, apply)
    }
}

@Composable
internal fun rememberThemeOrigin(): ThemeOrigin {
    val reveal = LocalThemeReveal.current
    return remember(reveal) { ThemeOrigin(reveal) }
}

internal fun themeRevealExtent(size: Size, origin: Offset): Float =
    hypot(max(origin.x, size.width - origin.x), max(origin.y, size.height - origin.y)) + 1f

internal fun themeRevealAllowed(width: Int, height: Int): Boolean =
    width > 0 && height > 0 && width.toLong() * height <= 5_000_000L

/**
 * Capture the previous surface exactly once, and only on an explicit color change.
 * Nested RenderNodes are mutable: freeze the display list before changing the palette.
 * The result is memory-only and retired on pause, navigation or a privacy change.
 */
internal class ThemeReveal(
    private val context: GraphicsContext,
    private val scope: CoroutineScope,
    private val canRecord: () -> Boolean,
    private val freeze: suspend (GraphicsLayer) -> ImageBitmap = { it.toImageBitmap() },
) {
    private class Capture(val layer: GraphicsLayer, val commit: () -> Unit) {
        val recorded = CompletableDeferred<Boolean>()
    }

    private class Frame(val image: ImageBitmap, val origin: Offset, val contract: Boolean) {
        var progress by mutableFloatStateOf(0f)
    }

    private var pending by mutableStateOf<Capture?>(null)
    private var retained by mutableStateOf<Frame?>(null)
    private var animation: Job? = null
    private var owner = 0
    internal val active get() = pending != null || retained != null

    fun interrupt() {
        ++owner
        animation?.cancel()
        animation = null
        val owed = pending
        pending = null
        retained = null
        owed?.commit?.invoke()
    }

    fun change(origin: Offset, contract: Boolean, apply: () -> Unit) {
        // A rapid second choice must not discard the preceding preference write.
        val previous = retained
        interrupt()
        if (!scope.isActive || !canRecord() || !origin.isSpecified ||
            !origin.x.isFinite() || !origin.y.isFinite()) {
            apply()
            return
        }
        val layer = try {
            context.createGraphicsLayer()
        } catch (_: RuntimeException) {
            apply()
            return
        } catch (_: OutOfMemoryError) {
            apply()
            return
        }
        retained = previous
        val request = Capture(layer, apply)
        val id = owner
        pending = request
        animation = scope.launch(start = CoroutineStart.UNDISPATCHED) {
            val snapshot = try {
                withTimeoutOrNull(150L) {
                    if (request.recorded.await() && canRecord()) freeze(layer) else null
                }
            } catch (cancelled: CancellationException) {
                // A cancelled capture is not necessarily a cancelled preference.
                // Explicit interruption has already committed via interrupt().
                if (owner != id || !isActive) throw cancelled
                null
            } catch (_: Exception) {
                null
            } catch (_: OutOfMemoryError) {
                null
            } finally {
                context.releaseGraphicsLayer(layer)
            }
            if (owner != id) return@launch
            pending = null
            val frame = if (snapshot == null || !canRecord()) null else Frame(snapshot, origin, contract)
            retained = frame
            request.commit()
            if (frame == null) return@launch
            try {
                // Allow the StateFlow-backed theme to arrive under the opaque old surface.
                withFrameNanos { }
                animate(0f, 1f, animationSpec = tween(390, easing = FastOutSlowInEasing)) { value, _ ->
                    frame.progress = value
                }
            } finally {
                if (owner == id) retained = null
            }
        }
    }

    private fun DrawScope.paintOld(frame: Frame?, path: Path) {
        // Rendering into a software bitmap (e.g. a system preview) cannot draw a
        // hardware snapshot. Never force a CPU copy of a potentially private page.
        if (frame == null || !canRecord() || !drawContext.canvas.nativeCanvas.isHardwareAccelerated) return
        val image = frame.image
        if (size.width.toInt() != image.width || size.height.toInt() != image.height) return
        val progress = frame.progress
        if (progress <= 0f) { drawImage(image); return }
        if (progress >= 1f) return
        val radius = themeRevealExtent(size, frame.origin) *
            (if (frame.contract) 1f - progress else progress)
        path.reset()
        path.addOval(Rect(frame.origin, radius))
        clipPath(path, if (frame.contract) ClipOp.Intersect else ClipOp.Difference) { drawImage(image) }
    }

    val modifier = Modifier.drawWithCache {
        val circle = Path()
        onDrawWithContent {
            val request = pending
            if (request != null && !request.recorded.isCompleted) {
                if (drawContext.canvas.nativeCanvas.isHardwareAccelerated && canRecord() &&
                    themeRevealAllowed(size.width.toInt(), size.height.toInt())) {
                    request.layer.record {
                        this@onDrawWithContent.drawContent()
                        paintOld(retained, circle)
                    }
                    drawLayer(request.layer)
                    request.recorded.complete(true)
                    return@onDrawWithContent
                }
                request.recorded.complete(false)
            }
            drawContent()
            paintOld(retained, circle)
        }
    }
}

@Composable
internal fun rememberThemeReveal(privateMode: Boolean): ThemeReveal {
    val scope = rememberCoroutineScope()
    val context = LocalGraphicsContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val access = rememberWenkuAccessibility()
    val enabled = Build.VERSION.SDK_INT >= 28 && LocalRenderQuality.current.decorativeEffects &&
        access.decorativeMotion && !access.highContrast && !privateMode
    val controller = remember(scope, context, lifecycle, enabled) {
        ThemeReveal(context, scope, canRecord = {
            enabled && lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)
        })
    }
    DisposableEffect(lifecycle, controller) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_PAUSE || event == Lifecycle.Event.ON_STOP) controller.interrupt()
        }
        lifecycle.addObserver(observer)
        onDispose {
            lifecycle.removeObserver(observer)
            controller.interrupt()
        }
    }
    return controller
}
