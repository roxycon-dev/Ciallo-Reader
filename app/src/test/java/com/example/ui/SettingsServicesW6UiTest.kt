package com.example.ui

import android.content.ClipboardManager
import android.content.Context
import android.content.ContextWrapper
import android.content.pm.ApplicationInfo
import android.graphics.BitmapFactory
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.staggeredgrid.LazyVerticalStaggeredGrid
import androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridCells
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Surface
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import com.example.data.CredentialVault
import com.example.data.PreferencesManager
import com.example.data.VaultCredential
import com.example.i18n.AppLanguage
import com.example.i18n.AppLocale
import com.example.i18n.LocalStrings
import com.example.i18n.StringTable
import com.example.source.BookSource
import com.example.source.LoginCredential
import com.example.source.SourceCapabilities
import com.example.source.network.DohProvider
import com.example.source.network.NetworkSettings
import com.example.source.network.ProxyMode
import com.example.transfer.TransferArtwork
import com.example.transfer.TransferPeer
import com.example.transfer.TransferPhase
import com.example.transfer.TransferProgress
import com.example.transfer.TransferProgressReadout
import com.example.transfer.TransferSessionState
import com.example.transfer.transferPeerCards
import com.example.ui.comic.ComicReaderTestActivity
import com.example.ui.components.LocalRenderQuality
import com.example.ui.components.RenderQuality
import com.example.ui.feedback.LocalReduceMotion
import com.example.ui.source.SourceGroup
import com.example.ui.source.SourceGroupCard
import com.example.ui.source.sourceRowTag
import com.example.ui.source.SourceGroupKind
import com.example.ui.theme.MyApplicationTheme
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.RoborazziOptions
import com.github.takahirom.roborazzi.RoborazziTaskType
import com.github.takahirom.roborazzi.captureRoboImage
import java.io.File
import kotlinx.coroutines.CompletableDeferred
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Real settings composables, with no network client, platform keystore or physical clipboard. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "zh-rCN-w390dp-h920dp-mdpi")
@OptIn(ExperimentalRoborazziApi::class)
class SettingsServicesW6UiTest {
    @get:Rule val compose = createAndroidComposeRule<ComicReaderTestActivity>()
    @get:Rule val fixtures = TemporaryFolder()

    private fun screen(
        quality: RenderQuality = RenderQuality.MINIMAL, dark: Boolean = false,
        body: @Composable () -> Unit,
    ) {
        compose.setContent {
            MyApplicationTheme(darkTheme = dark) {
                CompositionLocalProvider(
                    LocalRenderQuality provides quality,
                    LocalReduceMotion provides quality.minimal,
                ) { Surface { body() } }
            }
        }
    }

    private fun frame(name: String): File {
        val file = File("build/reports/w6-services/$name.png")
        file.parentFile?.mkdirs()
        compose.onRoot().captureRoboImage(
            file.absolutePath, roborazziOptions = RoborazziOptions(taskType = RoborazziTaskType.Record),
        )
        assertTrue(file.length() > 0)
        return file
    }

    @Test fun movingLightStopsAtTheFailureRingWithoutAnIdleClock() {
        var response by mutableStateOf<LinkReadback?>(null)
        compose.mainClock.autoAdvance = false
        screen(quality = RenderQuality.MID) {
            NetworkLinkChart("DoH", testing = response == null, reading = response)
        }
        fun pixels(name: String): IntArray {
            val image = checkNotNull(BitmapFactory.decodeFile(frame(name).absolutePath))
            val values = IntArray(image.width * image.height)
            image.getPixels(values, 0, image.width, 0, 0, image.width, image.height)
            image.recycle()
            return values
        }
        compose.mainClock.advanceTimeBy(175L)
        val start = pixels("link-running-1")
        compose.mainClock.advanceTimeBy(390L)
        val later = pixels("link-running-2")
        assertTrue(start.indices.count { start[it] != later[it] } > 16)
        compose.runOnIdle { response = LinkReadback(803, failure = "Offline fixture") }
        compose.mainClock.advanceTimeBy(740L)
        compose.onNodeWithText("803 ms").assertExists()
        val rest = pixels("link-failed")
        compose.mainClock.advanceTimeBy(465L)
        assertArrayEquals(rest, pixels("link-settled"))
        compose.mainClock.autoAdvance = true
    }

    @Test fun networkValidatesBeforeTestAndRendersOnlyTheLatestResult() {
        var state by mutableStateOf(NetworkSettings())
        var calls = 0
        val pending = CompletableDeferred<LinkReadback>()
        screen {
            NetworkToolboxPage(
                state, { update -> state = update(state); true },
                probe = {
                    when (++calls) {
                        1 -> LinkReadback(42, 204)
                        2 -> LinkReadback(109, 407)
                        else -> pending.await()
                    }
                }, onBack = {},
            )
        }
        compose.onNodeWithText("网络工具箱").assertIsDisplayed()
        compose.onNodeWithTag("network_host").assertDoesNotExist()
        compose.onNodeWithTag("network_doh").performClick()
        compose.onNodeWithText("阿里 DNS").performClick()
        compose.runOnIdle { assertEquals(DohProvider.ALI, state.dohProvider) }
        compose.onNodeWithText("HTTP").performClick()
        compose.onNodeWithTag("network_test").performClick()
        compose.onNodeWithText("请填写有效代理地址和端口").assertExists()
        compose.onNodeWithTag("network_host").performTextReplacement("fixture.invalid")
        compose.onNodeWithTag("network_port").performTextReplacement("70000")
        compose.onNodeWithTag("network_test").performClick()
        compose.runOnIdle { assertEquals(0, calls) }
        compose.onNodeWithTag("network_port").performTextReplacement("8080")
        compose.onNodeWithTag("network_test").performClick()
        compose.onNodeWithText("42 ms").assertIsDisplayed()
        compose.onNodeWithText("连接成功").assertIsDisplayed()
        compose.runOnIdle {
            assertEquals(1, calls)
            assertEquals("fixture.invalid", state.proxyHost)
            assertEquals(8080, state.proxyPort)
        }
        frame("network-success")
        compose.onNodeWithTag("network_test").performClick()
        compose.onNodeWithText("HTTP 407").assertExists()
        compose.onNodeWithText("42 ms").assertDoesNotExist()
        compose.runOnIdle { state = state.copy(preferIpv4 = !state.preferIpv4) }
        compose.onNodeWithText("HTTP 407").assertDoesNotExist()
        compose.onNodeWithTag("network_test").performClick()
        compose.onNodeWithTag("network_test").assertIsNotEnabled()
        compose.onNodeWithText("直连").performClick()
        compose.runOnIdle { pending.complete(LinkReadback(177, 204)) }
        compose.onNodeWithTag("network_host").assertDoesNotExist()
        compose.onNodeWithText("177 ms").assertDoesNotExist()
        compose.runOnIdle { assertEquals(3, calls) }
    }

    @Test fun secureStorageFailureNeverStartsAProbeAndHelpUsesASheet() {
        val state = NetworkSettings(proxyMode = ProxyMode.HTTP, proxyHost = "fixture.invalid")
        screen(quality = RenderQuality.HIGH, dark = true) {
            NetworkToolboxPage(
                state, { false }, { error("No connectivity check expected") }, {},
            )
        }
        compose.onNodeWithTag("network_test").performClick()
        compose.onNodeWithText("系统安全存储不可用，代理密码未保存").assertExists()
        frame("network-dark")
        compose.onNodeWithContentDescription("使用说明").performClick()
        compose.onNodeWithText("网络工具箱使用说明").assertExists()
        compose.onNodeWithText("知道了").performScrollTo().performClick()
        compose.onNodeWithText("网络工具箱使用说明").assertDoesNotExist()
    }

    @Test fun vaultMasksByDefaultAndCopiesExactlyTheButtonLabelledField() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val fake = context.getSharedPreferences("settings_services_fixture", Context.MODE_PRIVATE)
        CredentialVault.testPrefs = fake
        try {
            val sample = VaultCredential("demo-a", "纸上资料馆", "Fixture A", "synthetic-only")
            assertTrue(CredentialVault.save(context, sample))
            screen(quality = RenderQuality.MID) {
                CredentialVaultScreen(listOf(SampleSource("demo-a", "纸上资料馆"), SampleSource("demo-b", "花园藏书阁"))) {}
            }
            compose.onNodeWithText("密码箱").assertIsDisplayed()
            compose.onNodeWithText(sample.password).assertDoesNotExist()
            compose.onNodeWithContentDescription("显示密码").performClick()
            compose.onNodeWithText(sample.password).assertIsDisplayed()
            compose.mainClock.autoAdvance = false
            compose.onNodeWithContentDescription("隐藏密码").performClick()
            compose.mainClock.advanceTimeByFrame()
            compose.onNodeWithText(sample.password, useUnmergedTree = true).assertDoesNotExist()
            compose.mainClock.autoAdvance = true
            frame("vault-masked")
            val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            for ((label, value) in listOf("复制账号" to sample.username, "复制密码" to sample.password)) {
                compose.onNodeWithContentDescription(label).assertIsDisplayed().performClick()
                compose.runOnIdle {
                    val clip = checkNotNull(clipboard.primaryClip)
                    assertEquals(value, clip.getItemAt(0).text.toString())
                    assertTrue(clip.description.extras?.getBoolean("android.content.extra.IS_SENSITIVE") == true)
                }
            }
            compose.onNodeWithContentDescription("删除").performClick()
            compose.onNodeWithText("删除密码箱账号").assertExists()
            compose.onNodeWithText("取消").performClick()
            compose.onNodeWithText("删除密码箱账号").assertDoesNotExist()
            compose.runOnIdle { assertEquals(sample, CredentialVault.get(context, sample.sourceId)) }
            compose.onNodeWithText("添加账号").performClick()
            compose.onNodeWithText("花园藏书阁").performClick().assertIsSelected()
            compose.onNodeWithText("保存").assertIsNotEnabled()
        } finally {
            CredentialVault.testPrefs = null
        }
    }

    @Test
    @Config(sdk = [34], qualifiers = "en-rUS-w320dp-h760dp-mdpi")
    fun narrowEnglishLargeTypeKeepsProxyAndCopyActionsReadable() {
        val prior = AppLocale.language
        AppLocale.language = AppLanguage.EN
        try {
            var vault by mutableStateOf(false)
            screen(quality = RenderQuality.MID, dark = true) {
                val density = LocalDensity.current
                CompositionLocalProvider(
                    LocalDensity provides Density(density.density, 1.6f),
                    LocalStrings provides StringTable(AppLanguage.EN),
                ) {
                    if (!vault) {
                        NetworkToolboxPage(
                            NetworkSettings(proxyMode = ProxyMode.HTTP, proxyHost = "fixture.invalid"),
                            { false }, { error("No test tap") }, {},
                        )
                    } else {
                        Column(Modifier.fillMaxWidth().padding(16.dp)) {
                            VaultRow(
                                VaultCredential("demo", "Sample", "Fixture A", "placeholder"),
                                {}, {}, { false },
                            )
                        }
                    }
                }
            }
            fun checkLabel(text: String, scroll: Boolean) {
                val node = compose.onNodeWithText(text, useUnmergedTree = true)
                if (scroll) node.performScrollTo()
                node.assertIsDisplayed()
                val layouts = mutableListOf<TextLayoutResult>()
                node.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
                if (scroll) frame("network-320-en")
                else frame("vault-320-en")
                assertTrue(
                    "$text must not ellipsize: " + layouts.map {
                        "${it.size} lines=${it.lineCount} width=${it.didOverflowWidth} height=${it.didOverflowHeight}"
                    },
                    layouts.isNotEmpty() && layouts.none { it.hasVisualOverflow },
                )
            }
            checkLabel("Save proxy", true)
            checkLabel("Test proxy", true)
            compose.runOnIdle { vault = true }
            checkLabel("Account", false)
            checkLabel("Password", false)
            compose.onNodeWithText("placeholder").assertDoesNotExist()
        } finally {
            AppLocale.language = prior
        }
    }

    @Test fun settingsEntryClearsOnlyTheChosenSyntheticCacheRow() {
        // Isolate every path the scanner can visit, including the APK and external storage slots.
        val root = fixtures.newFolder("storage")
        val packageStub = fixtures.newFile("sample-fixture.apk").apply { writeBytes(ByteArray(512)) }
        val sandbox = object : ContextWrapper(compose.activity) {
            override fun getDataDir() = root
            override fun getCacheDir() = File(root, "cache").apply { mkdirs() }
            override fun getFilesDir() = File(root, "files").apply { mkdirs() }
            override fun getExternalCacheDirs(): Array<File> = emptyArray()
            override fun getExternalMediaDirs(): Array<File> = emptyArray()
            override fun getExternalFilesDirs(type: String?): Array<File> = emptyArray()
            override fun getApplicationInfo() = ApplicationInfo(baseContext.applicationInfo).apply {
                sourceDir = packageStub.absolutePath
                splitSourceDirs = null
            }
        }
        fun sample(dir: File, name: String, bytes: Int) = File(dir, name).apply {
            check(canonicalFile.toPath().startsWith(root.canonicalFile.toPath()))
            parentFile?.mkdirs()
            writeBytes(ByteArray(bytes))
        }
        val chosen = sample(sandbox.cacheDir, "ehimg/fixture", 16000)
        val other = sample(sandbox.cacheDir, "image_cache/fixture", 4096)
        val offline = sample(sandbox.filesDir, "downloads/fixture.txt", 8192)
        val prefs = PreferencesManager(compose.activity)
        var open by mutableStateOf(false)
        screen {
            if (!open) SettingsTabScreen(prefs, emptyList(), onOpenCacheManager = { open = true })
            else CompositionLocalProvider(LocalContext provides sandbox) {
                CacheManagementScreen { open = false }
            }
        }
        compose.onAllNodes(hasScrollToNodeAction()).onFirst().performScrollToNode(hasText("缓存管理"))
        compose.onNodeWithText("缓存管理").performClick()
        val clean = hasContentDescription("清理网页图片缓存")
        compose.waitUntil(12_000) { compose.onAllNodes(clean).fetchSemanticsNodes().isNotEmpty() }
        compose.onNode(clean).assertIsEnabled()
        frame("cache-page-before")
        compose.onNode(clean).performClick()
        compose.waitUntil(12_000) {
            !chosen.exists() && compose.onAllNodes(clean).fetchSemanticsNodes().isEmpty()
        }
        compose.onNodeWithText("图片加载缓存").assertExists()
        assertEquals(4096L, other.length())
        assertEquals(8192L, offline.length())
        frame("cache-page-after")
    }

    @Test fun storageRetargetsWhileTheOriginalClockIsStillRunning() {
        var target by mutableStateOf(StorageBreakdown(600, 210, 150, 40))
        lateinit var rendered: State<StorageFrame>
        compose.mainClock.autoAdvance = false
        screen(quality = RenderQuality.MID) {
            rendered = rememberStorageFrame(target, reduceMotion = false)
            Column(Modifier.fillMaxWidth().padding(16.dp)) {
                StorageOverview(rendered, systemMeasured = false) { "$it B" }
            }
        }
        compose.mainClock.advanceTimeBy(800L)
        compose.onNodeWithText("1000 B").assertIsDisplayed()
        frame("storage-before")
        compose.runOnIdle { target = StorageBreakdown(0, 210, 150, 40) }
        // Give each recomposition and LaunchedEffect a frame, even on a paused Android main looper.
        repeat(12) {
            compose.mainClock.advanceTimeByFrame()
            compose.waitForIdle()
        }
        val mid = compose.runOnIdle { rendered.value }
        frame("storage-during")
        assertTrue("Expected 400 < total < 1000, got $mid", mid.amounts.total in 401L..999L)
        assertEquals(1f, mid.extent, 0f)
        compose.runOnIdle { target = StorageBreakdown(0, 210, 150, 0) }
        compose.mainClock.advanceTimeBy(64L)
        compose.runOnIdle { assertTrue(rendered.value.amounts.total in 360L..mid.amounts.total) }
        compose.mainClock.advanceTimeBy(700L)
        compose.onNodeWithText("360 B").assertIsDisplayed()
        frame("storage-after")
        compose.mainClock.autoAdvance = true
    }

    @Test fun transferFiguresAndPeerActionsFollowUpdatesWithoutDiscovery() {
        val first = TransferPeer("fixture-a", "Demo tablet")
        val second = TransferPeer("fixture-b", "Demo phone")
        val third = TransferPeer("fixture-c", "Demo reader")
        var peers by mutableStateOf(listOf(first, second))
        var chosen: TransferPeer? = null
        val phase = TransferPhase.TRANSFERRING
        var progress by mutableStateOf(TransferProgress(phase, 1024, 2048, 256))
        screen(quality = RenderQuality.MID) {
            val state = TransferSessionState(phase, progress = progress)
            Column {
                TransferArtwork(state)
                TransferProgressReadout(state)
                LazyVerticalGrid(columns = GridCells.Fixed(1)) {
                    transferPeerCards(peers, motion = true) { chosen = it }
                }
            }
        }
        fun checkDigits(text: String) {
            val layouts = mutableListOf<TextLayoutResult>()
            compose.onNodeWithText(text, useUnmergedTree = true).assertIsDisplayed()
                .performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
            assertEquals("tnum", layouts.single().layoutInput.style.fontFeatureSettings)
        }
        checkDigits("50%")
        checkDigits("1 KiB / 2 KiB")
        checkDigits("256 B/s  ·  约剩 4 秒")
        frame("transfer-fixture-before")
        compose.runOnIdle {
            peers = listOf(third, second, first)
            progress = TransferProgress(phase, 3072, 4096, 512)
        }
        checkDigits("75%")
        checkDigits("3 KiB / 4 KiB")
        checkDigits("512 B/s  ·  约剩 2 秒")
        val top = compose.onNodeWithText(third.name).assertIsDisplayed().fetchSemanticsNode().boundsInRoot.top
        val bottom = compose.onNodeWithText(first.name).assertIsDisplayed().fetchSemanticsNode().boundsInRoot.top
        assertTrue(top < bottom)
        compose.onNodeWithText(first.name).performClick()
        compose.runOnIdle {
            assertEquals(first, chosen)
            peers = listOf(second, third)
        }
        compose.onNodeWithText(first.name).assertDoesNotExist()
        compose.onNodeWithText(third.name).performClick()
        compose.runOnIdle { assertEquals(third, chosen) }
        frame("transfer-fixture-after")
    }

    @Test fun disabledSourceStillRespondsAndCollapsedCardIsExactlyTheHeader() {
        val source = SampleSource("demo-a", "纸上资料馆")
        val group = SourceGroup("合成书源", SourceGroupKind.NOVEL, listOf(source))
        var enabled by mutableStateOf(true)
        var expanded by mutableStateOf(true)
        screen(quality = RenderQuality.MID) {
            SourceGroupCard(
                group, expanded, false, { expanded = !expanded }, {}, null,
                mapOf(source.id to enabled), { _, new -> enabled = new }, {}, {}, {},
                Modifier.testTag("source_group"),
            )
        }
        compose.onNodeWithContentDescription("1 / 1", useUnmergedTree = true).assertExists()
        compose.onNode(isToggleable()).performClick()
        compose.onNodeWithContentDescription("0 / 1", useUnmergedTree = true).assertExists()
        frame("source-disabled")
        compose.onNode(isToggleable()).performClick()
        compose.runOnIdle { assertTrue(enabled) }
        compose.onNodeWithText(group.title).performClick()
        compose.onNodeWithText(source.name).assertDoesNotExist()
        compose.onNodeWithTag("source_group").assertHeightIsEqualTo(48.dp)
        compose.onNodeWithText(group.title).performClick()
        compose.onNodeWithText(source.name).assertIsDisplayed()
    }

    @Test fun expandedComicTailReceivesStandardSwitchTapsAfterReordering() =
        assertComicTailSwitchTaps(RenderQuality.MID)

    @Test fun expandedComicTailReceivesAnimatedSwitchTapsAfterReordering() =
        assertComicTailSwitchTaps(RenderQuality.HIGH)

    private fun assertComicTailSwitchTaps(quality: RenderQuality) {
        val sources = (0 until 24).map { SampleSource("comic-$it", "Comic source $it", comic = true) }
        var order by mutableStateOf(sources)
        var enabled by mutableStateOf(sources.associate { it.id to true })
        var lastToggled: String? = null
        screen(quality = quality) {
            // Match the production scroll container and glass clipping on a tall,
            // fully expanded panel. The original fixture only called semantics
            // actions, bypassing actual coordinate hit testing.
            com.example.ui.glasskit.GlassKitHost(topGradientHeight = 0.dp) {
                LazyVerticalStaggeredGrid(
                    columns = StaggeredGridCells.Fixed(1),
                    modifier = Modifier.fillMaxSize().testTag("source_list"),
                ) {
                    item {
                        SourceGroupCard(
                            SourceGroup("Comic sources", SourceGroupKind.COMIC, order),
                            expanded = true, showAll = true,
                            onToggleExpand = {}, onToggleShowAll = {},
                            activeSourceId = null, enabledStates = enabled,
                            onToggleEnable = { source, next ->
                                lastToggled = source.id
                                enabled = enabled + (source.id to next)
                            },
                            onOpenLogin = {}, onOpenNodeManager = {}, onDelete = {},
                        )
                    }
                    item { androidx.compose.material3.Text("End of source list") }
                }
            }
        }
        fun toggle(id: String, expected: Boolean) {
            compose.onNodeWithTag("source_list").performScrollToIndex(1)
            val target = compose.onNode(isToggleable() and hasAnyAncestor(hasTestTag(sourceRowTag(id))),
                useUnmergedTree = true)
            target.assertIsDisplayed().performTouchInput { click(center) }
            compose.runOnIdle {
                assertEquals(id, lastToggled)
                assertEquals(expected, enabled[id])
            }
        }
        val originalTail = sources.takeLast(3)
        originalTail.forEach {
            toggle(it.id, false)
            toggle(it.id, true)
        }
        compose.runOnIdle { order = order.takeLast(3) + order.dropLast(3) }
        val newTail = order.takeLast(3)
        newTail.forEach { toggle(it.id, false) }
        compose.runOnIdle {
            originalTail.forEach { assertEquals(true, enabled[it.id]) }
            newTail.forEach { assertEquals(false, enabled[it.id]) }
        }
    }

    private class SampleSource(override val id: String, override val name: String, comic: Boolean = false) : BookSource {
        override val capabilities = SourceCapabilities(supportOnlineText = !comic, supportComic = comic)
        override suspend fun search(keyword: String): Nothing = error("No data access")
        override suspend fun getDetail(bookId: String): Nothing = error("No data access")
        override suspend fun getDownloadInfo(bookId: String): Nothing = error("No data access")
        override suspend fun login(credential: LoginCredential): Nothing = error("No login")
        override suspend fun logout(): Nothing = error("No logout")
        override suspend fun isLoggedIn() = false
    }
}
