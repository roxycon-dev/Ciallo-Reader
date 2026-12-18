package com.example.source.sync

import android.content.Context
import android.os.SystemClock
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.MainActivity
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Native production navigation and components with an injectable, strictly androidTest-only
 * controller backend. Run on a fresh dedicated AVD; it does NOT verify the GitHub endpoint.
 */
@RunWith(AndroidJUnit4::class)
class SourceCatalogNativeFlowDeviceTest {
    @get:Rule val compose = createEmptyComposeRule()

    @Test fun launchChecksOnceToggleOffThenManualControlStillUpdates() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        require(android.os.Build.FINGERPRINT.contains("generic") || android.os.Build.MODEL.contains("sdk_gphone")) {
            "Run on dedicated QA emulator only"
        }
        val context = instrumentation.targetContext
        val appPrefs = context.getSharedPreferences("novel_reader_prefs", Context.MODE_PRIVATE)
        // Profile belongs to this fresh isolated, dedicated AVD.
        check(appPrefs.edit().putBoolean("has_seen_onboarding", true)
            .putBoolean("has_seen_welcome", false)
            .putBoolean("splash_pure_mode", true)
            .putString("app_language", "zh")
            .putInt("render_quality", 2).commit())
        val syncPrefs = context.getSharedPreferences("source_sync_native_fixture", Context.MODE_PRIVATE)
        check(syncPrefs.edit().clear().commit())
        val requestCount = AtomicInteger()
        val backend = object : SourceCatalogSyncBackend {
            override suspend fun restore() = SourceCatalogStatus(1, 2, 1)
            override suspend fun refresh(stillRequested: () -> Boolean): SourceCatalogRefresh? {
                if (!stillRequested()) return null
                val count = requestCount.incrementAndGet()
                return SourceCatalogRefresh(SourceCatalogStatus(1 + count, 2, 1), true)
            }
        }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        val controller = SourceCatalogSyncController(
            scope, backend, object : SourceCatalogSyncPreferences {
                override fun loadAutoSync() = syncPrefs.getBoolean("auto_sync", true)
                override fun saveAutoSync(enabled: Boolean) {
                    check(syncPrefs.edit().putBoolean("auto_sync", enabled).commit())
                }
                override fun lastCheckedAt() = syncPrefs.getLong("last_check_ms", 0L).takeIf { it > 0L }
                override fun saveLastCheckedAt(value: Long) {
                    check(syncPrefs.edit().putLong("last_check_ms", value).commit())
                }
            }, SystemClock::elapsedRealtime, System::currentTimeMillis, launchDelayMillis = 100
        )
        // No patched production APK or public injection contract. Reflection exists only in the test APK.
        val privateAppController = SourceCatalogRuntime::class.java.getDeclaredField("controller")
        privateAppController.isAccessible = true
        var initial: Any? = null
        var scenario: ActivityScenario<MainActivity>? = null
        try {
            instrumentation.runOnMainSync {
                initial = privateAppController.get(null)
                privateAppController.set(null, controller)
            }
            scenario = ActivityScenario.launch(MainActivity::class.java)
            compose.waitUntil(30_000) {
                controller.state.value.phase == SourceCatalogSyncPhase.Updated && requestCount.get() == 1
            }
            compose.waitUntil(30_000) { compose.onAllNodesWithText("设置").fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithText("设置").performClick()
            compose.waitUntil(15_000) { compose.onAllNodesWithTag("settings_content").fetchSemanticsNodes().isNotEmpty() }
            if (compose.onAllNodesWithTag("settings_group_Network").fetchSemanticsNodes().isNotEmpty()) {
                compose.onNodeWithTag("settings_group_Network").performClick()
            }
            compose.onNodeWithTag("settings_content").performScrollToNode(hasTestTag("source_catalog_auto_sync"))
            compose.onNodeWithTag("source_catalog_auto_sync").assertIsDisplayed().assertIsOn().performClick().assertIsOff()
            assertFalse(syncPrefs.getBoolean("auto_sync", true))

            // The main activity really recreates; the app-process controller must not restart its check.
            scenario.recreate()
            compose.waitUntil(20_000) { compose.onAllNodesWithText("书库").fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithText("书库").performClick()
            compose.waitUntil(20_000) {
                compose.onAllNodesWithTag("welcome_source_manage_card").fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithTag("welcome_source_manage_card").performScrollTo().performClick()
            compose.waitUntil(20_000) {
                compose.onAllNodesWithTag("source_catalog_sync_now").fetchSemanticsNodes().isNotEmpty()
            }
            assertEquals(1, requestCount.get())
            compose.onNodeWithTag("source_catalog_sync_now").assertIsDisplayed().assertIsEnabled().performClick()
            compose.waitUntil(20_000) { requestCount.get() == 2 && controller.state.value.revision == 3 }
            compose.onNodeWithTag("source_catalog_sync_metadata")
                .assertTextContains("目录版本 3", substring = true)
            assertFalse(syncPrefs.getBoolean("auto_sync", true))
            capture("source-sync-manual")
        } finally {
            scenario?.close()
            scope.cancel()
            instrumentation.runOnMainSync { privateAppController.set(null, initial) }
            syncPrefs.edit().clear().commit()
        }
    }

    private fun capture(label: String) {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val bitmap = instrumentation.uiAutomation.takeScreenshot() ?: return
        try {
            val file = java.io.File(instrumentation.targetContext.getExternalFilesDir(null), "$label.png")
            file.outputStream().use { assertTrue(bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it)) }
        } finally {
            bitmap.recycle()
        }
    }
}
