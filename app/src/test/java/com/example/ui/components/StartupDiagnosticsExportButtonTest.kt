package com.example.ui.components

import android.app.Activity
import android.content.Intent
import android.net.Uri
import androidx.activity.ComponentActivity
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.result.ActivityResultRegistry
import androidx.activity.result.ActivityResultRegistryOwner
import androidx.activity.result.contract.ActivityResultContract
import androidx.core.app.ActivityOptionsCompat
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class StartupDiagnosticsExportButtonTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private data class SaveRequest(val requestCode: Int, val intent: Intent)

    // Keep the real CreateDocument contract and activity-result registration/callback.
    // The external Android document picker is the boundary we simulate, since its
    // platform launch is not reliably captured by Robolectric's Activity shadow.
    private fun installButton(): Pair<ActivityResultRegistry, () -> SaveRequest> {
        var request: SaveRequest? = null
        val registry = object : ActivityResultRegistry() {
            override fun <I, O> onLaunch(
                requestCode: Int,
                contract: ActivityResultContract<I, O>,
                input: I,
                options: ActivityOptionsCompat?,
            ) {
                request = SaveRequest(requestCode, contract.createIntent(compose.activity, input))
            }
        }
        val owner = object : ActivityResultRegistryOwner {
            override val activityResultRegistry = registry
        }
        compose.setContent {
            CompositionLocalProvider(LocalActivityResultRegistryOwner provides owner) {
                MaterialTheme { StartupDiagnosticsExportButton() }
            }
        }
        return registry to { compose.runOnIdle { checkNotNull(request) { "Save picker was not launched" } } }
    }

    @Test fun visibleButtonOpensASaveDialogAndCancellationKeepsItUsable() {
        val (registry, saveRequest) = installButton()
        compose.onNodeWithTag("export_startup_diagnostics_button").assertIsDisplayed().assertHasClickAction().performClick()
        val request = saveRequest()
        assertEquals(Intent.ACTION_CREATE_DOCUMENT, request.intent.action)
        assertEquals("text/plain", request.intent.type)
        compose.runOnIdle {
            assertTrue(registry.dispatchResult(request.requestCode, Activity.RESULT_CANCELED, null))
        }
        compose.onNodeWithText("导出启动诊断").assertIsEnabled()
    }

    @Test fun selectedDestinationReceivesTheCompleteDiagnosticBundle() {
        val (registry, saveRequest) = installButton()
        compose.onNodeWithTag("export_startup_diagnostics_button").performClick()
        val request = saveRequest()
        val destination = File(compose.activity.cacheDir, "diagnostic-test-export.txt")
        try {
            compose.runOnIdle {
                assertTrue(registry.dispatchResult(request.requestCode, Activity.RESULT_OK,
                    Intent().setData(Uri.fromFile(destination))))
            }
            compose.waitUntil(10_000) { destination.isFile && destination.length() > 100 }
            compose.waitForIdle()
            val report = destination.readText()
            assertTrue(report.contains("Ciallo Reader diagnostic bundle"))
            assertTrue(report.contains("Current threads"))
            assertTrue(report.contains("historical process exits"))
            compose.onNodeWithText("导出启动诊断").assertIsEnabled()
        } finally { destination.delete() }
    }
}
