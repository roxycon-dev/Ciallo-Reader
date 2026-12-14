package com.example.ui.feedback

import androidx.compose.animation.core.animate
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import com.example.ui.components.LocalRenderQuality
import com.example.ui.wenku.WenkuMotion
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * Release tangent in the same units as the animated value (pixels or fractions).
 * A hold must not replay an old flick. Ignore duplicate event times; cap the
 * tangent relative to the current displacement so tiny pulls never fly away.
 */
internal class ReleaseTangent {
    private var time = Long.MIN_VALUE
    private var previous = 0f
    private var speed = 0f

    fun clear() {
        time = Long.MIN_VALUE
        speed = 0f
    }

    fun sample(value: Float, now: Long = android.os.SystemClock.uptimeMillis()) {
        if (!value.isFinite()) {
            clear()
            return
        }
        if (time != Long.MIN_VALUE && now == time) return
        val elapsed = now - time
        speed = if (time == Long.MIN_VALUE || elapsed !in 1..100L) 0f
        else {
            val slope = (value - previous) * (1000f / elapsed)
            if (!slope.isFinite()) 0f else if (slope * speed <= 0f) slope else .35f * speed + .65f * slope
        }
        previous = value
        time = now
    }

    fun release(distance: Float, now: Long = android.os.SystemClock.uptimeMillis()): Float {
        if (time == Long.MIN_VALUE || !distance.isFinite() || !speed.isFinite()) return 0f
        val age = now - time
        if (age !in 0L..96L) return 0f
        val limit = kotlin.math.abs(distance) * 12f
        val weight = ((96f - age) / 64f).coerceIn(0f, 1f)
        return speed.coerceIn(-limit, limit) * weight
    }
}

/** Pointer events write directly. Only release allocates an animation job. */
@Stable
internal class GestureTravel(
    private val scope: CoroutineScope,
    private val reduced: () -> Boolean,
) {
    var value by mutableFloatStateOf(0f)
        private set
    private var returnJob: Job? = null

    private val tangent = ReleaseTangent()

    fun follow(distance: Float, eventMillis: Long = android.os.SystemClock.uptimeMillis()) {
        returnJob?.cancel()
        returnJob = null
        value = if (distance.isFinite()) distance else 0f
        if (value == 0f) tangent.clear() else tangent.sample(value, eventMillis)
    }

    fun settle(eventMillis: Long = android.os.SystemClock.uptimeMillis()) {
        val origin = value
        val velocity = tangent.release(origin, eventMillis)
        tangent.clear()
        if (origin == 0f || reduced()) {
            follow(0f)
            return
        }
        returnJob?.cancel()
        returnJob = scope.launch {
            animate(origin, 0f, initialVelocity = velocity, animationSpec = WenkuMotion.spring()) { position, _ ->
                value = position
            }
        }
    }
}

@Composable
internal fun rememberGestureTravel(): GestureTravel {
    val scope = rememberCoroutineScope()
    val reduced by rememberUpdatedState(LocalReduceMotion.current || LocalRenderQuality.current.minimal)
    return remember(scope) { GestureTravel(scope) { reduced } }
}
