package com.example.ui.feedback

import android.content.Context
import android.provider.Settings
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.core.app.ApplicationProvider
import com.example.ui.theme.MyApplicationTheme
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SharedAppHapticsTest {
    @get:Rule val compose = createComposeRule()

    @Test fun manyCardsShareOneObserverAndReleaseItWithTheHost() {
        val resolver = ApplicationProvider.getApplicationContext<Context>().contentResolver
        val key = Settings.System.HAPTIC_FEEDBACK_ENABLED
        val uri = Settings.System.getUriFor(key)
        val shadow = shadowOf(resolver)
        fun observerCount() = shadow.getContentObservers(uri).size
        val before = observerCount()
        fun system(value: Int) {
            Settings.System.putInt(resolver, key, value)
            resolver.notifyChange(uri, null)
        }
        system(1)
        val visible = mutableStateOf(true)
        val enabled = mutableStateOf(true)
        lateinit var current: List<AppHaptics>
        compose.setContent {
            if (visible.value) MyApplicationTheme {
                CompositionLocalProvider(LocalHapticsEnabled provides enabled.value) {
                    val cards = List(24) { rememberAppHaptics() }
                    SideEffect { current = cards }
                }
            }
        }
        compose.waitForIdle()
        val service = current.first()
        compose.waitUntil(5_000) { service.systemEnabled }
        assertTrue(current.all { it === service })
        assertTrue(observerCount() == before + 1)
        compose.runOnIdle { enabled.value = false }
        compose.waitForIdle()
        assertNotSame(service, current.first())
        assertFalse(current.first().systemEnabled)
        compose.runOnIdle { enabled.value = true }
        compose.waitForIdle()
        assertSame(service, current.first())
        system(0)
        compose.waitUntil(5_000) { !service.systemEnabled }
        system(1)
        compose.waitUntil(5_000) { service.systemEnabled }
        compose.runOnIdle { visible.value = false }
        compose.waitForIdle()
        compose.waitUntil(5_000) { observerCount() == before && !service.systemEnabled }
    }
}
