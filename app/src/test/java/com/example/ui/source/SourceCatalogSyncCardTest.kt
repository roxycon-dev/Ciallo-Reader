package com.example.ui.source

import androidx.compose.foundation.layout.Column
import androidx.compose.material3.Surface
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.Density
import com.example.i18n.AppLanguage
import com.example.i18n.AppLocale
import com.example.source.sync.SourceCatalogSyncFailure
import com.example.source.sync.SourceCatalogSyncPhase
import com.example.source.sync.SourceCatalogSyncUiState
import com.example.ui.comic.ComicReaderTestActivity
import com.example.ui.components.LocalRenderQuality
import com.example.ui.components.RenderQuality
import com.example.ui.feedback.LocalReduceMotion
import com.example.ui.theme.MyApplicationTheme
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "zh-rCN-w320dp-h840dp-mdpi")
class SourceCatalogSyncCardTest {
    @get:Rule val compose = createAndroidComposeRule<ComicReaderTestActivity>()
    @After fun restoreLanguage() { AppLocale.language = AppLanguage.ZH }

    @Test fun manualSyncIsDisabledWhileCheckingAndPreservesOldRevisionOnFailure() {
        var invocations = 0
        var state by mutableStateOf(SourceCatalogSyncUiState(revision = 7, managedSourceCount = 3))
        compose.setContent {
            MyApplicationTheme {
                CompositionLocalProvider(
                    LocalReduceMotion provides true,
                    LocalRenderQuality provides RenderQuality.MINIMAL,
                    LocalDensity provides Density(LocalDensity.current.density, 1.55f),
                ) {
                    Surface {
                        SourceCatalogSyncCard(state, {
                            invocations++
                            state = state.copy(phase = SourceCatalogSyncPhase.Checking)
                        })
                    }
                }
            }
        }
        compose.onNodeWithText("官方书源仓库").assertIsDisplayed()
        compose.onNodeWithTag("source_catalog_sync_now").assertIsEnabled().performClick()
        compose.onNodeWithTag("source_catalog_sync_now").assertIsNotEnabled()
        compose.onNodeWithTag("source_catalog_sync_status").assertTextContains("正在检查官方书源…")
        compose.runOnIdle {
            assertEquals(1, invocations)
            state = state.copy(phase = SourceCatalogSyncPhase.Failed, failure = SourceCatalogSyncFailure.Offline)
        }
        compose.onNodeWithText("无网络连接").assertIsDisplayed()
        compose.onNodeWithText("保留本地规则与自定义书源。").assertIsDisplayed()
        compose.onNodeWithTag("source_catalog_sync_metadata").assertTextContains("目录版本 7", substring = true)
        compose.onNodeWithText("重试同步").assertIsDisplayed()
        compose.onNodeWithTag("source_catalog_sync_now").assertIsEnabled().performClick()
        compose.runOnIdle {
            assertEquals(2, invocations)
            state = state.copy(phase = SourceCatalogSyncPhase.Updated, revision = 8, failure = null, appliedRuleCount = 2)
        }
        compose.onNodeWithTag("source_catalog_sync_status").assertTextContains("官方目录已同步")
        compose.onNodeWithTag("source_catalog_sync_metadata").assertTextContains("目录版本 8", substring = true)
        compose.onNodeWithTag("source_catalog_sync_metadata").assertTextContains("目录收录 3 个书源", substring = true)
        compose.onNodeWithTag("source_catalog_sync_metadata").assertTextContains("2 个书源使用仓库配置", substring = true)
    }

    @Test fun englishAtLargeFontHasSingleAccessibleSwitchAndManualSyncDoesNotDependOnIt() {
        AppLocale.language = AppLanguage.EN
        var checked by mutableStateOf(true)
        var manualInvocations = 0
        var writes = 0
        compose.setContent {
            MyApplicationTheme(darkTheme = true) {
                CompositionLocalProvider(
                    LocalReduceMotion provides false,
                    LocalRenderQuality provides RenderQuality.HIGH,
                    LocalDensity provides Density(LocalDensity.current.density, 1.35f),
                ) {
                    Surface {
                        Column {
                            SourceCatalogAutoSyncSetting(checked, {
                                writes++
                                checked = it
                            })
                            SourceCatalogSyncCard(SourceCatalogSyncUiState(phase = SourceCatalogSyncPhase.UpToDate), {
                                manualInvocations++
                            })
                        }
                    }
                }
            }
        }
        compose.onAllNodes(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Switch)).assertCountEquals(1)
        compose.onNodeWithText("Sync sources on launch").assertIsDisplayed()
        compose.onNodeWithTag("source_catalog_auto_sync").assertIsOn().performClick()
        compose.onNodeWithTag("source_catalog_auto_sync").assertIsOff()
        compose.onNodeWithText("Automatic sync is off. You can still sync in Manage sources.").assertIsDisplayed()
        compose.onNodeWithText("Catalog is up to date").assertIsDisplayed()
        compose.onNodeWithTag("source_catalog_sync_now").performClick()
        compose.runOnIdle {
            assertEquals(1, writes)
            assertEquals(1, manualInvocations)
            assertEquals(false, checked)
        }
    }

    @Test fun displaysDateSequenceVersionLabelWhenProvided() {
        val state = SourceCatalogSyncUiState(
            phase = SourceCatalogSyncPhase.UpToDate,
            revision = 24,
            versionLabel = "2026.12.25.01",
            managedSourceCount = 40,
        )
        compose.setContent {
            MyApplicationTheme {
                CompositionLocalProvider(
                    LocalReduceMotion provides true,
                    LocalRenderQuality provides RenderQuality.MINIMAL,
                ) {
                    Surface {
                        SourceCatalogSyncCard(state, {})
                    }
                }
            }
        }
        compose.onNodeWithTag("source_catalog_sync_metadata")
            .assertTextContains("目录版本 2026.12.25.01", substring = true)
    }
}
