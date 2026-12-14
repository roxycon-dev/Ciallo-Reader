package com.example.god

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorManager
import androidx.activity.ComponentActivity
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.lifecycle.Lifecycle
import com.example.ui.feedback.ProvideMotion
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowSensor
import org.robolectric.shadows.SensorEventBuilder

internal class FoilSensorFixture(context: Context, type: Int = Sensor.TYPE_GAME_ROTATION_VECTOR) {
    val manager = shadowOf(context.getSystemService(SensorManager::class.java))
    private val sensor = ShadowSensor.newInstance(type)
    private var nanos = 0L
    val listeners get() = manager.listeners.count { manager.hasListener(it, sensor) }
    init { manager.addSensor(sensor) }

    fun pose(pitch: Double, roll: Double = 0.0, samples: Int = 24) {
        val a = Math.toRadians(pitch) * .5
        val b = Math.toRadians(roll) * .5
        // qX(pitch) * qY(roll), in Android's [x, y, z, w] rotation-vector order.
        val event = SensorEventBuilder.newBuilder().setSensor(sensor).setValues(floatArrayOf(
            (sin(a) * cos(b)).toFloat(), (cos(a) * sin(b)).toFloat(),
            (sin(a) * sin(b)).toFloat(), (cos(a) * cos(b)).toFloat()
        )).build()
        repeat(samples) {
            nanos += 20_000_000L
            event.timestamp = nanos
            manager.sendSensorEventToListeners(event, sensor)
        }
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28, 33])
class GodFoilSensorTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test fun relativePoseSurvivesAnUprightHoldAndRecentersOnResume() {
        val fixture = FoilSensorFixture(compose.activity)
        assertTrue(compose.activity.hasRotationSensor())
        var enabled by mutableStateOf(true)
        var reduce by mutableStateOf(false)
        lateinit var pose: GodTilt
        var compositions = 0
        compose.setContent {
            ProvideMotion(reduceMotion = reduce, hapticsEnabled = false) {
                pose = rememberGodTilt(enabled)
                SideEffect { compositions++ }
            }
        }
        compose.waitForIdle()
        val initialCompositions = compositions
        compose.runOnIdle {
            assertEquals(1, fixture.listeners)
            fixture.pose(62.0)
            assertEquals(0f, pose.y, .05f)
            fixture.pose(67.0)
            assertEquals(5f, abs(pose.y), .12f)
            fixture.pose(62.0, 16.0)
            assertEquals(8f, abs(pose.x), .12f)
        }
        compose.waitForIdle()
        assertEquals(initialCompositions, compositions)
        val scenario = compose.activityRule.scenario
        scenario.moveToState(Lifecycle.State.STARTED)
        assertEquals(0, fixture.listeners)
        assertEquals(0f, pose.x)
        scenario.moveToState(Lifecycle.State.RESUMED)
        compose.runOnIdle {
            assertEquals(1, fixture.listeners)
            fixture.pose(-32.0, -17.0)
            assertEquals(0f, pose.x, .05f)
            assertEquals(0f, pose.y, .05f)
            enabled = false
        }
        compose.runOnIdle {
            assertEquals(0, fixture.listeners)
            enabled = true
            reduce = true
        }
        compose.runOnIdle {
            assertEquals(0, fixture.listeners)
            assertEquals(0f, pose.y)
            reduce = false
        }
        compose.runOnIdle { assertEquals(1, fixture.listeners) }
    }

    @Test fun noSensorAndFailedRegistrationFallBackToStillMaterials() {
        assertFalse(compose.activity.hasRotationSensor())
        var enabled by mutableStateOf(true)
        lateinit var pose: GodTilt
        compose.setContent {
            ProvideMotion(reduceMotion = false, hapticsEnabled = false) {
                pose = rememberGodTilt(enabled)
            }
        }
        compose.runOnIdle {
            assertEquals(0f, pose.x)
            assertEquals(0f, pose.y)
            enabled = false
        }
        compose.waitForIdle()
        val fixture = FoilSensorFixture(compose.activity, Sensor.TYPE_ROTATION_VECTOR)
        fixture.manager.setForceListenersToFail(true)
        try {
            compose.runOnIdle { enabled = true }
            compose.runOnIdle {
                assertEquals(0, fixture.listeners)
                assertEquals(0f, pose.y)
            }
        } finally {
            fixture.manager.setForceListenersToFail(false)
        }
    }
}
