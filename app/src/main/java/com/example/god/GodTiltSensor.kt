package com.example.god

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.view.Surface
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import kotlin.math.abs

/** Lazy prefetch and off-screen statistics cards must not own a sensor. */
internal class GodExhibitViewport {
    var visible by mutableStateOf(false)
        private set

    val observer = Modifier.onGloballyPositioned { coordinates ->
        visible = coordinates.isAttached && !coordinates.boundsInWindow().isEmpty
    }
}

private fun SensorManager.rotationVector(): Sensor? =
    getDefaultSensor(Sensor.TYPE_GAME_ROTATION_VECTOR) ?: getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR)

internal fun Context.canObserveGodTilt(): Boolean = runCatching {
    getSystemService(SensorManager::class.java)?.rotationVector() != null
}.getOrDefault(false)

/**
 * Measure roll/pitch relative to the first pose after resume. An absolute pitch cap
 * would stick to +8° almost all the time on a phone held upright. Remap before taking
 * the difference so horizontal motion still tracks the glass after a rotation.
 */
private class GodPoseFilter(private val maxDeg: Float, rotation: Int) {
    private val raw = FloatArray(9)
    private val neutral = FloatArray(9)
    private val current = FloatArray(9)
    private val delta = FloatArray(3)
    private val axisX = when (rotation) {
        Surface.ROTATION_90 -> SensorManager.AXIS_Y
        Surface.ROTATION_180 -> SensorManager.AXIS_MINUS_X
        Surface.ROTATION_270 -> SensorManager.AXIS_MINUS_Y
        else -> SensorManager.AXIS_X
    }
    private val axisY = when (rotation) {
        Surface.ROTATION_90 -> SensorManager.AXIS_MINUS_X
        Surface.ROTATION_180 -> SensorManager.AXIS_MINUS_Y
        Surface.ROTATION_270 -> SensorManager.AXIS_X
        else -> SensorManager.AXIS_Y
    }
    private var known = false
    private var previous = 0L
    private var x = 0f
    private var y = 0f

    fun clear(state: GodTilt) {
        known = false
        x = 0f
        y = 0f
        state.x = 0f
        state.y = 0f
    }

    fun update(values: FloatArray, nanos: Long, state: GodTilt) {
        if (values.size < 3) return
        for (i in 0 until minOf(values.size, 4)) if (!values[i].isFinite()) return
        SensorManager.getRotationMatrixFromVector(raw, values)
        if (!SensorManager.remapCoordinateSystem(raw, axisX, axisY, current)) return
        if (!known) {
            current.copyInto(neutral)
            previous = nanos
            known = true
            return
        }
        SensorManager.getAngleChange(delta, current, neutral)
        if (!delta[1].isFinite() || !delta[2].isFinite()) return
        val dt = (nanos - previous).takeIf { it > 0L }?.coerceAtMost(100_000_000L) ?: 20_000_000L
        previous = nanos
        val gain = dt.toFloat() / (68_000_000f + dt)
        val roll = Math.toDegrees(delta[2].toDouble()).toFloat().coerceIn(-maxDeg, maxDeg)
        val pitch = Math.toDegrees(delta[1].toDouble()).toFloat().coerceIn(-maxDeg, maxDeg)
        x += (roll - x) * gain
        y += (pitch - y) * gain
        // Don't invalidate every jacket for subpixel sensor noise at rest.
        if (abs(state.x - x) >= .04f) state.x = x
        if (abs(state.y - y) >= .04f) state.y = y
    }
}

/** A paused, unsupported or disabled ranking owns no sensor and shows a static material. */
internal fun observeGodTilt(
    context: Context,
    lifecycle: Lifecycle,
    state: GodTilt,
    maxDeg: Float,
    rotation: Int,
): () -> Unit {
    val manager = context.getSystemService(SensorManager::class.java) ?: return {}
    val sensor = runCatching { manager.rotationVector() }.getOrNull() ?: return {}
    val filter = GodPoseFilter(maxDeg, rotation)
    var listening = false
    val listener = object : SensorEventListener {
        override fun onSensorChanged(event: SensorEvent) {
            if (listening) filter.update(event.values, event.timestamp, state)
        }
        override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
    }
    fun stop() {
        if (listening) {
            listening = false
            manager.unregisterListener(listener, sensor)
        }
        filter.clear(state)
    }
    val observer = LifecycleEventObserver { _, event ->
        when (event) {
            Lifecycle.Event.ON_RESUME -> if (!listening) {
                listening = runCatching {
                    manager.registerListener(listener, sensor, SensorManager.SENSOR_DELAY_GAME)
                }.getOrDefault(false)
            }
            Lifecycle.Event.ON_PAUSE, Lifecycle.Event.ON_STOP, Lifecycle.Event.ON_DESTROY -> stop()
            else -> Unit
        }
    }
    lifecycle.addObserver(observer)
    return {
        lifecycle.removeObserver(observer)
        stop()
    }
}
