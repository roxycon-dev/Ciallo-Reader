package com.example.ui.wenku

import android.os.Build
import androidx.activity.BackEventCompat
import androidx.activity.compose.BackHandler
import androidx.activity.compose.PredictiveBackHandler
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.spring
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import com.example.ui.feedback.ReleaseTangent
import kotlinx.coroutines.launch

/** Release pose is shared by the last page frame and the first translucent cover frame. */
internal data class ReaderReturnPose(val progress: Float, val direction: Float) {
    fun at(flight: Float): Float {
        // Keep both layers precisely aligned until the cover is opaque, then settle to the shelf.
        val t = backFraction(flight / (1f - CLOSE_FADE_IN))
        return progress * (t * t * (3f - 2f * t))
    }
}

internal class ReaderReturnMotion {
    var progress by mutableFloatStateOf(0f)
        private set
    var direction by mutableFloatStateOf(1f)
        private set
    private var generation = 0
    private var rebound: Job? = null
    private val tangent = ReleaseTangent()

    fun begin(): Int {
        rebound?.cancel()
        tangent.clear()
        return ++generation
    }

    fun move(gesture: Int, event: BackEventCompat) {
        if (gesture != generation) return
        direction = if (event.swipeEdge == BackEventCompat.EDGE_RIGHT) -1f else 1f
        progress = backFraction(event.progress)
        tangent.sample(progress)
    }

    fun release(): ReaderReturnPose? {
        begin()
        return if (progress <= 0f) null else ReaderReturnPose(progress, direction)
    }

    fun reset() {
        begin()
        progress = 0f
    }

    fun cancel(gesture: Int, scope: CoroutineScope) {
        if (gesture != generation || progress <= 0f) return
        val start = progress
        val velocity = tangent.release(start)
        tangent.clear()
        rebound = scope.launch {
            animate(start, 0f, initialVelocity = velocity, animationSpec = spring(dampingRatio = 1f, stiffness = 480f)) { value, _ ->
                if (gesture == generation) progress = backFraction(value)
            }
        }
    }
}

/** Register before reader content so inner dialogs, sheets and editor callbacks retain priority. */
@Composable
internal fun ReaderBackSurface(
    motion: ReaderReturnMotion,
    animate: Boolean,
    closing: Boolean,
    onBack: () -> Unit,
    content: @Composable () -> Unit
) {
    val transform = rememberPredictiveReturn(motion, animate, closing, onBack)
    Box(Modifier.fillMaxSize().then(transform)) { content() }
}

/** Attach to the real surface (including dialog windows), never an invisible route behind it. */
@Composable
internal fun rememberPredictiveReturn(
    motion: ReaderReturnMotion,
    animate: Boolean,
    closing: Boolean,
    onBack: () -> Unit,
): Modifier {
    val currentBack by rememberUpdatedState(onBack)
    val currentClosing by rememberUpdatedState(closing)
    val preview by rememberUpdatedState(animate)
    if (Build.VERSION.SDK_INT < 34) {
        BackHandler { if (!currentClosing) currentBack() }
        return Modifier
    }
    val scope = rememberCoroutineScope()
    PredictiveBackHandler { events ->
        val gesture = if (currentClosing) null else motion.begin()
        try {
            events.collect { event ->
                if (gesture != null && preview && !currentClosing) motion.move(gesture, event)
            }
            if (gesture != null && !currentClosing) currentBack()
        } catch (cancelled: CancellationException) {
            // The gesture coroutine is cancelled; a separate composition scope owns the rebound.
            if (gesture != null && !currentClosing) motion.cancel(gesture, scope)
            throw cancelled
        }
    }
    return Modifier.predictiveCard(
        progress = { if (preview || currentClosing) motion.progress else 0f },
        direction = { motion.direction }
    )
}
