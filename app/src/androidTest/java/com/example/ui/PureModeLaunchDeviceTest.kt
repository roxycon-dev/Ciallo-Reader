package com.example.ui

import android.content.Context
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.MainActivity
import com.example.data.StartupDiagnostics
import java.io.File
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class PureModeLaunchDeviceTest {
    @get:Rule val compose = createEmptyComposeRule()
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val prefs = context.getSharedPreferences("novel_reader_prefs", Context.MODE_PRIVATE)
    private val keys = setOf("splash_pure_mode", "has_seen_onboarding")
    private val before = prefs.all.filterKeys { it in keys }
    private val marker = "test:launch:" + System.nanoTime()
    private var scenario: ActivityScenario<MainActivity>? = null

    @After fun restore() {
        scenario?.close()
        val editor = prefs.edit()
        keys.forEach { editor.remove(it) }
        before.forEach { (key, value) -> editor.putBoolean(key, value as Boolean) }
        assertTrue(editor.commit())
    }

    // Read just this launch's existing route breadcrumbs, not a full diagnostic export.
    private fun routes(): List<String> {
        val timeline = File(context.filesDir, "diagnostic-events.txt")
        if (!timeline.isFile) return emptyList()
        return timeline.readText().substringAfterLast(marker, "").lineSequence()
            .filter { " route:" in it }.map { it.substringAfter(" route:").trim() }.toList()
    }

    private fun awaitRoute(destination: String) {
        compose.waitUntil(30_000) {
            val visible = if (destination == "home") {
                compose.onAllNodesWithText("我的书架").fetchSemanticsNodes().isNotEmpty()
            } else {
                compose.onAllNodesWithTag("onboarding_skip_button").fetchSemanticsNodes().isNotEmpty()
            }
            visible && routes().lastOrNull() == destination
        }
        compose.waitForIdle()
    }

    private fun launch(pure: Boolean, seen: Boolean) {
        assertTrue(prefs.edit().putBoolean("splash_pure_mode", pure)
            .putBoolean("has_seen_onboarding", seen).commit())
        StartupDiagnostics.breadcrumb(context, marker)
        scenario = ActivityScenario.launch(MainActivity::class.java)
        val target = if (seen) "home" else "onboarding"
        awaitRoute(target)
        assertEquals(if (pure) listOf(target) else listOf("splash", target), routes().distinct())
        assertEquals(seen, prefs.getBoolean("has_seen_onboarding", false))
        scenario!!.onActivity { assertTrue(it.fullyDrawnReporter.isFullyDrawnReported) }
    }

    @Test fun pureReturningLaunchStartsAtHome() = launch(pure = true, seen = true)

    @Test fun pureFirstLaunchKeepsOnboardingAndRestoresHome() {
        launch(pure = true, seen = false)
        compose.onNodeWithTag("onboarding_skip_button").performClick()
        awaitRoute("home")
        assertTrue(prefs.getBoolean("has_seen_onboarding", false))
        assertTrue(prefs.edit().putBoolean("splash_pure_mode", false).commit())
        scenario!!.recreate()
        awaitRoute("home")
        assertEquals(listOf("onboarding", "home"), routes().distinct())
    }

    @Test fun regularReturningLaunchStillShowsPoster() = launch(pure = false, seen = true)

    @Test fun regularFirstLaunchStillShowsPosterAndOnboarding() = launch(pure = false, seen = false)
}
