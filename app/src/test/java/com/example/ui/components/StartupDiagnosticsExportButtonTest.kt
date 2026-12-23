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
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.util.concurrent.atomic.AtomicReference

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [28], qualifiers = "zh-rCN-w360dp-h640dp-160dpi")
class StartupDiagnosticsExportButtonTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private data class SaveRequest(val requestCode: Int, val intent: Intent)

    // Keep the real CreateDocument contract and activity-result registration/callback.
    // The external Android document picker is the boundary we simulate, since its
    // platform launch is not reliably captured by Robolectric's Activity shadow.
    private fun installButton(): Pair<ActivityResultRegistry, () -> SaveRequest> {
        val request = AtomicReference<SaveRequest>()
        val activity = compose.activity
        val registry = object : ActivityResultRegistry() {
            override fun <I, O> onLaunch(
                requestCode: Int,
                contract: ActivityResultContract<I, O>,
                input: I,
                options: ActivityOptionsCompat?,
            ) {
                request.set(SaveRequest(requestCode, contract.createIntent(activity, input)))
            }
        }
        val owner = object : ActivityResultRegistryOwner {
            override val activityResultRegistry = registry
        }
        compose.setContent {
            CompositionLocalProvider(LocalActivityResultRegistryOwner provides owner) {
                MaterialTheme {
                    // Place the real full-width button inside the screen, not at the
                    // system status-bar boundary of a bare test Activity.
                    Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
                        StartupDiagnosticsExportButton()
                    }
                }
            }
        }
        return registry to {
            compose.runOnIdle {
                // ActivityResultRegistry.onLaunch is synchronous for the real CreateDocument
                // contract. Include the recorded picker exception, if the production
                // handler caught one, rather than presenting another opaque timeout.
                checkNotNull(request.get()) {
                    val diagnostic = File(activity.filesDir, "startup-diagnostic.txt")
                    val pickerFailure = runCatching {
                        diagnostic.useLines { lines ->
                            lines.filter {
                                it == "stage=diagnostic-picker" || it.startsWith("Exception:")
                            }.take(2).joinToString(" ")
                        }
                    }.getOrDefault("")
                    "Save picker was not launched. ${pickerFailure.ifBlank { "No captured picker failure" }}"
                }
            }
        }
    }

    private fun activateSaveButton() {
        // Invoke the actual accessible button action. This is the same callback used
        // by touch/keyboard and avoids testing Robolectric's synthetic pointer dispatch
        // here (the common AppActionButton already has dedicated touch-input tests).
        compose.onNodeWithTag("export_startup_diagnostics_button")
            .assertIsDisplayed().assertIsEnabled().assertHasClickAction()
            .performSemanticsAction(SemanticsActions.OnClick) {
                assertTrue("The accessible save action must consume activation", it())
            }
    }

    @Test fun visibleButtonOpensASaveDialogAndCancellationKeepsItUsable() {
        val (registry, saveRequest) = installButton()
        activateSaveButton()
        val request = saveRequest()
        assertEquals(Intent.ACTION_CREATE_DOCUMENT, request.intent.action)
        assertEquals("text/plain", request.intent.type)
        val title = request.intent.getStringExtra(Intent.EXTRA_TITLE)
        assertTrue("The created document must have a diagnostic filename", title != null &&
            title.startsWith("Ciallo-Reader-diagnostic-") && title.endsWith(".txt"))
        compose.runOnIdle {
            assertTrue(registry.dispatchResult(request.requestCode, Activity.RESULT_CANCELED, null))
        }
        compose.onNodeWithText("导出启动诊断").assertIsEnabled()
    }

    @Test fun selectedDestinationReceivesTheCompleteDiagnosticBundle() {
        val (registry, saveRequest) = installButton()
        activateSaveButton()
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
