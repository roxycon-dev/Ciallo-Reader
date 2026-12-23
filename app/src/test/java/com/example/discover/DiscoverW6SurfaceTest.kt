package com.example.discover

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color as AndroidColor
import android.graphics.drawable.BitmapDrawable
import android.net.Uri
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Surface
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.Density
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import coil.request.ImageRequest
import com.example.i18n.AppLanguage
import com.example.i18n.AppLocale
import com.example.source.ComicInfo
import com.example.source.SearchBook
import com.example.source.SourceManager
import com.example.source.SourceResult
import com.example.ui.components.CatalogFlights
import com.example.ui.components.LocalCatalogFlights
import com.example.ui.components.LocalRenderQuality
import com.example.ui.components.RenderQuality
import com.example.ui.feedback.LocalReduceMotion
import com.example.ui.theme.MyApplicationTheme
import com.github.takahirom.roborazzi.*
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

/** Synthetic, offline source. Exercise page routing rather than a second hand-built preview. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "zh-rCN-w390dp-h844dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class DiscoverW6SurfaceTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private val flights = CatalogFlights()
    private var paneGeneration by mutableIntStateOf(0)
    private val calls = AtomicInteger()
    private val followed = mutableListOf<String>()
    private val opened = mutableListOf<String>()
    private var coverUris = emptyMap<Int, String>()
    private val decodedFixtureRanks = ConcurrentHashMap.newKeySet<Int>()
    private val fixtureFiles = mutableListOf<File>()

    @After
    fun removeCoverFixtures() {
        fixtureFiles.forEach { it.delete() }
    }
    private val source = object : DiscoverUiTest.FixtureSource("local-gallery") {
        override suspend fun discover(query: DiscoverQuery): SourceResult<DiscoverPage> {
            calls.incrementAndGet()
            return SourceResult.Success(DiscoverPage((1..18).map { n ->
                DiscoverEntry(
                    SearchBook("work-$n", id, "风筝集 $n", "山河社",
                        cover = coverUris[n], comicInfo = ComicInfo(tags = listOf("冒险"), status = "ongoing")),
                    updatedAt = System.currentTimeMillis() - 60_000L * n, rank = n,
                    latestChapter = "第 $n 话",
                )
            }))
        }
    }

    private fun mount(layout: DiscoverLayout, ranking: Boolean, reduced: Boolean, scale: Float = 1f) {
        val store = DiscoverStore(compose.activity)
        store.prefs.edit().clear().putBoolean("cache", false).putString("layout", layout.name)
            .putString("last_dimension", if (ranking) "RANKING" else "UPDATES")
            .putString("feed_aggregate", "").apply()
        val manager = SourceManager()
        runBlocking { manager.registerSource(source) }
        if (coverUris.isNotEmpty()) {
            // Keep the real Discover + Coil pipeline; opt the synthetic requests out of
            // hardware bitmaps and wall-clock crossfade for deterministic native screenshots.
            val model = ViewModelProvider(compose.activity, object : ViewModelProvider.Factory {
                @Suppress("UNCHECKED_CAST")
                override fun <T : ViewModel> create(modelClass: Class<T>): T =
                    DiscoverViewModel(manager, store, DiscoverPartition.COMIC) as T
            })["discover_COMIC", DiscoverViewModel::class.java]
            coverUris.forEach { (rank, uri) ->
                val cacheKey = "${source.id}|$uri"
                model.coverRequests.put(cacheKey, ImageRequest.Builder(compose.activity.applicationContext)
                    .data(uri).memoryCacheKey(cacheKey).diskCacheKey(cacheKey)
                    .allowHardware(false).crossfade(false)
                    .listener(onSuccess = { _, result ->
                        val bitmap = (result.drawable as? BitmapDrawable)?.bitmap
                        if (bitmap != null && !bitmap.isRecycled && bitmap.width > 0 && bitmap.height > 0) {
                            decodedFixtureRanks.add(rank)
                        }
                    })
                    .build())
            }
        }
        compose.setContent {
            MyApplicationTheme(darkTheme = reduced) {
                CompositionLocalProvider(
                    LocalDensity provides Density(LocalDensity.current.density, scale),
                    LocalCatalogFlights provides flights, LocalReduceMotion provides reduced,
                    LocalRenderQuality provides RenderQuality.MID,
                ) {
                    key(paneGeneration) {
                        Surface(Modifier.fillMaxSize()) {
                            DiscoverScreen(manager, emptyList(), emptySet(), { book, _ -> followed += book.id },
                                { opened += it.id }, {}, {}, downloadEntry = {
                                    com.example.library.DownloadCenterButton(com.example.library.DownloadIndicatorState()) {}
                                })
                        }
                    }
                }
            }
        }
        compose.waitUntil(15_000) {
            compose.onAllNodesWithText("风筝集 1", useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
        }
        compose.waitForIdle()
    }

    private fun shot(name: String) {
        val folder = File("build/reports/discover-w6").apply { mkdirs() }
        val file = File(folder, "$name.png")
        compose.onRoot().captureRoboImage(file.absolutePath,
            roborazziOptions = RoborazziOptions(taskType = RoborazziTaskType.Record))
        assertTrue(file.length() > 1024L)
    }

    private fun awaitPodiumArt() {
        compose.waitUntil(15_000) {
            (1..3).all { n ->
                // AsyncImage exposes its semantics before decoding; a local cover must
                // actually reach Coil's successful bitmap result as well.
                (n !in coverUris || n in decodedFixtureRanks) &&
                    compose.onAllNodesWithContentDescription("风筝集 $n", useUnmergedTree = true)
                        .fetchSemanticsNodes().isNotEmpty()
            }
        }
        compose.waitForIdle()
    }

    @Test fun layoutSwitchChangesRenderedRankingRowsAndSurvivesRemount() {
        mount(DiscoverLayout.GRID, ranking = true, reduced = true)
        fun card() = compose.onNodeWithText("风筝集 4").assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        fun choose(label: String, expected: DiscoverLayout) {
            compose.onNodeWithContentDescription("发现设置").performClick()
            compose.onNodeWithText(label).performClick()
            compose.onNodeWithText(label).assertIsSelected()
            assertEquals(expected, DiscoverStore(compose.activity).layout())
            compose.onNodeWithText("完成").performClick()
            compose.waitForIdle()
        }
        val grid = card()
        choose("列表", DiscoverLayout.LIST)
        val list = card()
        assertTrue("Grid=$grid List=$list", list.width > grid.width * 1.5f)
        choose("大图", DiscoverLayout.LARGE)
        val large = card()
        assertTrue("Large=$large List=$list", large.height > list.height * 1.3f)
        assertEquals(DiscoverLayout.GRID, DiscoverStore(compose.activity, DiscoverPartition.NOVEL).layout())
        compose.runOnIdle { paneGeneration++ }
        compose.waitUntil(15_000) {
            compose.onAllNodesWithText("风筝集 4").fetchSemanticsNodes().isNotEmpty()
        }
        assertEquals(large.height, card().height, 2f)
        choose("双列网格", DiscoverLayout.GRID)
        assertEquals(grid.width, card().width, 2f)
    }

    @Test fun realRankingOpensAllThreeDistinctVisibleFacesAndKeepsFourthRank() {
        mount(DiscoverLayout.GRID, ranking = true, reduced = false)
        awaitPodiumArt()
        val slots = (1..3).map { rank ->
            compose.onNodeWithTag("discover_podium_$rank").assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        }
        assertTrue(slots[1].right <= slots[0].left && slots[0].right <= slots[2].left)
        assertTrue(slots[0].top < slots[1].top && slots[1].top < slots[2].top)
        assertTrue(slots[0].width > slots[1].width)
        shot("podium")
        val before = calls.get()
        for (rank in 1..3) {
            compose.onNodeWithTag("discover_podium_$rank").performClick()
            compose.runOnIdle {
                val route = requireNotNull(flights.request)
                assertTrue(route.matches("local-gallery", "work-$rank"))
                assertTrue(route.source.bounds.width > 0f && route.source.bounds.height > 0f)
                assertTrue(slots[rank - 1].contains(route.source.bounds.center))
            }
        }
        compose.onNodeWithText("No.4", useUnmergedTree = true).assertIsDisplayed()
        assertEquals(listOf("work-1", "work-2", "work-3"), opened)
        assertEquals(before, calls.get())
    }

    private fun installPodiumCoverFixtures(name: String, dimensions: List<Pair<Int, Int>>) {
        decodedFixtureRanks.clear()
        coverUris = dimensions.mapIndexed { index, (w, h) ->
            val fixture = File(compose.activity.cacheDir, "$name-face-${index + 1}.png").also { fixtureFiles += it }
            val bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            val colors = IntArray(w * h) { pixel ->
                when (pixel / w) {
                    in 0 until h / 5 -> AndroidColor.RED
                    in (h * 4 / 5) until h -> AndroidColor.BLUE
                    else -> AndroidColor.GREEN
                }
            }
            bitmap.setPixels(colors, 0, w, 0, 0, w, h)
            fixture.outputStream().use { assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) }
            bitmap.recycle()
            (index + 1) to Uri.fromFile(fixture).toString()
        }.toMap()
    }

    private fun checkLandscapePodium(name: String) {
        val dimensions = listOf(120 to 240, 120 to 168, 180 to 120)
        installPodiumCoverFixtures(name, dimensions)
        mount(DiscoverLayout.GRID, ranking = true, reduced = true)
        awaitPodiumArt()
        val cells = (1..3).map { rank ->
            compose.onNodeWithTag("discover_podium_$rank").assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        }
        assertTrue(cells.zipWithNext().all { (a, b) -> a.right <= b.left }) // landscape 01 / 02 / 03
        for ((index, size) in dimensions.withIndex()) {
            val rank = index + 1
            val image = compose.onNodeWithContentDescription("风筝集 $rank", useUnmergedTree = true)
            val card = compose.onNodeWithTag("discover_podium_$rank")
            val expectedRatio = size.first.toFloat() / size.second
            val output = File("build/reports/discover-w6", "$name-face-$rank.png")
            output.parentFile!!.mkdirs()
            try {
                compose.waitUntil(12_000) {
                    val bounds = image.fetchSemanticsNode().boundsInRoot
                    bounds.height > 0 && kotlin.math.abs(bounds.width / bounds.height - expectedRatio) <= .035f
                }
            } finally {
                // On failure still retain the face to distinguish decoding, placement and capture problems.
                compose.onRoot().captureRoboImage(output.absolutePath,
                    roborazziOptions = RoborazziOptions(taskType = RoborazziTaskType.Record))
            }
            val face = image.fetchSemanticsNode().boundsInRoot
            val pixels = checkNotNull(BitmapFactory.decodeFile(output.absolutePath))
            try {
                val top = pixels.getPixel(face.center.x.toInt(), (face.top + face.height * .09f).toInt())
                val bottom = pixels.getPixel(face.center.x.toInt(), (face.top + face.height * .91f).toInt())
                val message = "rank=$rank screenshot=${pixels.width}x${pixels.height} top=${top.toUInt().toString(16)} bottom=${bottom.toUInt().toString(16)}"
                assertTrue(message, AndroidColor.red(top) > 204 && AndroidColor.blue(top) < 51 && AndroidColor.green(top) < 51)
                assertTrue(message, AndroidColor.blue(bottom) > 204 && AndroidColor.red(bottom) < 51 && AndroidColor.green(bottom) < 51)
            } finally {
                pixels.recycle()
            }
            assertEquals(expectedRatio, face.width / face.height, .035f)
            assertTrue(cells[index].contains(face.topLeft) && cells[index].contains(face.center))
            card.performClick()
            compose.runOnIdle {
                val flight = requireNotNull(flights.request)
                assertTrue(flight.matches("local-gallery", "work-$rank"))
                assertEquals(face.width, flight.source.bounds.width, 1f)
                assertEquals(face.height, flight.source.bounds.height, 1f)
            }
        }
        assertEquals(listOf("work-1", "work-2", "work-3"), opened)
        shot(name)
    }

    @Test @Config(qualifiers = "zh-rCN-w1280dp-h800dp-land-mdpi")
    fun landscapeTabletShowsEveryCoverEdgeInTheActualRankingEntry() = checkLandscapePodium("podium-1280-fit")

    @Test @Config(qualifiers = "zh-rCN-w900dp-h600dp-land-mdpi")
    fun narrowLandscapeTabletKeepsTheSameFullFaces() = checkLandscapePodium("podium-900-fit")

    @Test @Config(qualifiers = "zh-rCN-w320dp-h690dp-mdpi")
    fun compactLargeTypePodiumKeepsFollowAndLongPressSeparateFromOpen() {
        // This is an interaction/layout regression, not a fallback typography test.
        // Avoid racing the native EditorialCover raster work on Dispatchers.Default;
        // use real decoded local artwork, exactly as the landscape podium checks do.
        installPodiumCoverFixtures("podium-320-dark-130", listOf(120 to 240, 120 to 168, 180 to 120))
        mount(DiscoverLayout.LARGE, ranking = true, reduced = true, scale = 1.3f)
        awaitPodiumArt()
        compose.onNodeWithTag("discover_podium_1").assertIsDisplayed()
        val rail = compose.onNodeWithTag("discover_dimension_tabs").fetchSemanticsNode().boundsInRoot
        listOf("推荐", "更新", "榜单").forEach { text ->
            val tab = compose.onNodeWithText(text).assertIsDisplayed().fetchSemanticsNode().boundsInRoot
            assertTrue(tab.left >= rail.left && tab.right <= rail.right && tab.width >= 47f)
        }
        shot("podium-320-dark-130")
        compose.onNodeWithTag("download_tasks_entry").assertIsDisplayed()
        listOf("发现", "DISCOVER").forEach { label ->
            val layouts = mutableListOf<androidx.compose.ui.text.TextLayoutResult>()
            compose.onNodeWithText(label, useUnmergedTree = true).assertIsDisplayed()
                .performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.GetTextLayoutResult) { it(layouts) }
            // Compose may flag intrinsic paragraph width on a wrap-content label even when
            // the entire line fits. Check the visible end and the actual glyph positions.
            val line = layouts.single()
            assertEquals(1, line.lineCount)
            assertFalse("$label: ${line.size}, width overflow=${line.didOverflowWidth}, " +
                "height overflow=${line.didOverflowHeight}", line.hasVisualOverflow || line.isLineEllipsized(0))
            assertEquals(label.length, line.getLineEnd(0, visibleEnd = true))
            label.indices.forEach { index ->
                val box = line.getBoundingBox(index)
                assertTrue("$label[$index] outside ${line.size}: $box", box.width > 0 &&
                    box.left >= -.5f && box.right <= line.size.width + .5f)
            }
        }
        compose.onNode(hasContentDescription("加入我喜欢的") and
            hasAnyAncestor(hasTestTag("discover_podium_2")), useUnmergedTree = true).performClick()
        compose.onNodeWithTag("discover_podium_1").performTouchInput { longClick() }
        compose.onNodeWithText("不感兴趣").assertIsDisplayed()
        compose.onNodeWithText("分享").assertIsDisplayed()
        assertEquals(listOf("work-2"), followed)
        assertTrue(opened.isEmpty())
    }

    @Test fun switchingCategoryPlanesAndSearchingDoesNotCommitDraftOrHitSources() {
        var applied: Set<String>? = null
        var native: Pair<String, String>? = null
        val catalog = DiscoverCatalog(categories = listOf(DiscoverNativeCategory("shore", "远岸分区")))
        compose.setContent {
            MyApplicationTheme {
                CompositionLocalProvider(LocalRenderQuality provides RenderQuality.MID) {
                    DiscoverCategorySheet(emptyList(), emptySet(), listOf(source to catalog),
                        onApply = { applied = it }, onNative = { id, key -> native = id to key }, onDismiss = {})
                }
            }
        }
        compose.onNodeWithText("战斗").performClick()
        compose.onNodeWithText("冒险").performClick()
        compose.onNodeWithText("应用 2 项").assertIsDisplayed()
        compose.onNodeWithContentDescription("取消战斗").performClick()
        compose.onNodeWithText("应用 1 项").assertIsDisplayed()
        compose.onNodeWithText("书源分类").performScrollTo().performClick()
        compose.onNodeWithText("远岸分区").assertIsDisplayed()
        compose.onNode(hasSetTextAction()).performTextInput("远岸")
        compose.onNodeWithText("远岸分区").assertIsDisplayed()
        assertNull(applied)
        assertNull(native)
        compose.onNodeWithText("题材").performScrollTo().performClick()
        compose.onNodeWithText("应用 1 项").performClick()
        compose.waitForIdle()
        assertEquals(setOf("adventure"), applied)
        assertNull(native)
        assertEquals(0, calls.get())
    }

    @Test fun selectedAndDisabledSealsCannotChangeTheActiveSourceByAccident() {
        var choice: String? = null
        val other = DiscoverUiTest.FixtureSource("disabled")
        compose.setContent {
            MyApplicationTheme {
                CompositionLocalProvider(LocalReduceMotion provides true) {
                    DiscoverSourcePicker(listOf(source, other), mapOf("disabled" to false),
                        "local-gallery", { choice = it }, {}, {})
                }
            }
        }
        compose.onNodeWithTag("discover_source_local-gallery").assertIsSelected()
        compose.onNodeWithTag("discover_source_disabled").assertIsNotEnabled()
        assertNull(choice)
        compose.onNodeWithTag("discover_source_aggregate").performClick()
        compose.waitForIdle()
        assertEquals("aggregate", choice)
    }

    @Test fun swipeAwayAndBackRestoresTheSameRankNotTheRawPodiumIndex() {
        mount(DiscoverLayout.LIST, ranking = true, reduced = false)
        val grid = compose.onNodeWithTag("discover_content")
        grid.performScrollToIndex(6)
        val badge = compose.onNodeWithText("No.7", useUnmergedTree = true)
        val old = badge.assertIsDisplayed().fetchSemanticsNode().boundsInRoot.top
        grid.performTouchInput { swipeRight() }
        compose.waitUntil(12_000) {
            compose.onAllNodesWithText("风筝集 1").fetchSemanticsNodes().isNotEmpty() &&
                compose.onAllNodesWithTag("discover_podium").fetchSemanticsNodes().isEmpty()
        }
        compose.waitForIdle()
        grid.performTouchInput { swipeLeft() }
        compose.waitForIdle()
        val visible = compose.onAllNodes(hasText("No.", substring = true), useUnmergedTree = true)
            .fetchSemanticsNodes().map { it.config[androidx.compose.ui.semantics.SemanticsProperties.Text] }
        assertTrue("Expected rank 7 after restoring the ranking session. Visible: $visible",
            badge.isDisplayed())
        val restored = badge.fetchSemanticsNode().boundsInRoot.top
        assertEquals("The compact list should restore the same book and offset", old, restored, 2f)
        assertTrue(followed.isEmpty() && opened.isEmpty())
    }

    @Test fun englishLargeTypeKeepsLongSourceLabelsAndBothActionsReachable() {
        val language = AppLocale.language
        val long = object : DiscoverUiTest.FixtureSource("long") {
            override val name = "Gallery of collected editions and annotated manuscripts"
        }
        try {
            AppLocale.language = AppLanguage.EN
            compose.setContent {
                MyApplicationTheme {
                    CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, 1.6f),
                        LocalReduceMotion provides true) {
                        DiscoverSourcePicker(listOf(long), emptyMap(), "long", {}, {}, {})
                    }
                }
            }
            compose.onNodeWithText(long.name).assertIsDisplayed()
            val layouts = mutableListOf<androidx.compose.ui.text.TextLayoutResult>()
            compose.onNodeWithText(long.name).performSemanticsAction(
                androidx.compose.ui.semantics.SemanticsActions.GetTextLayoutResult) { it(layouts) }
            assertTrue(layouts.first().lineCount > 1)
            assertFalse(layouts.first().hasVisualOverflow)
            compose.onNodeWithContentDescription("Close source window").assertIsDisplayed()
            compose.onNodeWithText(AppLocale.t("管理书源")).assertIsDisplayed()
        } finally {
            AppLocale.language = language
        }
    }

    @Test fun heldElasticPhaseDoesNotRemeasureRailOrSelectAPreview() {
        val phase = mutableFloatStateOf(0f)
        val measures = AtomicInteger()
        val selected = AtomicInteger()
        compose.setContent {
            MyApplicationTheme {
                CompositionLocalProvider(LocalRenderQuality provides RenderQuality.MID) {
                    DiscoverMotionRail(
                        DiscoverRail.Dimension, listOf("For you", "Updates", "Rankings"), 0,
                        Modifier.fillMaxWidth().testTag("phase").layout { measurable, constraints ->
                            measures.incrementAndGet()
                            val placeable = measurable.measure(constraints)
                            layout(placeable.width, placeable.height) { placeable.place(0, 0) }
                        }, phase, onSelect = { selected.incrementAndGet() },
                    )
                }
            }
        }
        compose.waitForIdle()
        val before = measures.get()
        compose.mainClock.autoAdvance = false
        try {
            repeat(12) { i ->
                compose.runOnUiThread { phase.floatValue = (i + 1) / 12f }
                compose.mainClock.advanceTimeByFrame()
            }
        } finally {
            compose.mainClock.autoAdvance = true
        }
        compose.waitForIdle()
        assertEquals(before, measures.get())
        assertEquals(0, selected.get())
        compose.onNodeWithText("For you").assertIsSelected()
    }

    @Test fun oneTapPaintsOneBurstAndReturnsToExactlyTheIdleArtwork() {
        val taps = AtomicInteger()
        val reduced = mutableStateOf(false)
        compose.setContent {
            MyApplicationTheme {
                CompositionLocalProvider(LocalReduceMotion provides reduced.value,
                    LocalRenderQuality provides RenderQuality.MID) {
                    Box(Modifier.fillMaxSize()) {
                        FollowButton(false, false, Modifier.testTag("discover_follow")) { taps.incrementAndGet() }
                    }
                }
            }
        }
        compose.waitForIdle()
        fun pixels(): IntArray = compose.runOnIdle {
            val view = compose.activity.window.decorView
            val bitmap = android.graphics.Bitmap.createBitmap(view.width, view.height,
                android.graphics.Bitmap.Config.ARGB_8888)
            try {
                view.draw(android.graphics.Canvas(bitmap))
                IntArray(bitmap.width * bitmap.height).also {
                    bitmap.getPixels(it, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
                }
            } finally {
                bitmap.recycle()
            }
        }
        val button = compose.onNodeWithTag("discover_follow")
        compose.mainClock.autoAdvance = false
        try {
            val idle = pixels()
            button.performClick()
            compose.mainClock.advanceTimeBy(150)
            val transient = pixels()
            assertTrue("The imprint must alter visible pixels", idle.indices.count { idle[it] != transient[it] } > 18)
            compose.mainClock.advanceTimeBy(500)
            assertArrayEquals(idle, pixels())
            compose.runOnIdle { reduced.value = true }
            compose.mainClock.advanceTimeBy(80)
            val still = pixels()
            button.performClick()
            compose.mainClock.advanceTimeBy(150)
            assertArrayEquals(still, pixels())
            assertEquals(2, taps.get())
        } finally {
            compose.mainClock.autoAdvance = true
        }
    }

    @Test fun replacingACatalogDuringDismissCannotCommitAStaleNativeCategory() {
        val catalog = mutableStateOf(DiscoverCatalog(categories = listOf(DiscoverNativeCategory("a", "旧分类"))))
        var selected: String? = null
        val closed = AtomicInteger()
        compose.setContent {
            MyApplicationTheme {
                CompositionLocalProvider(LocalReduceMotion provides false, LocalRenderQuality provides RenderQuality.MID) {
                    DiscoverCategorySheet(emptyList(), emptySet(), listOf(source to catalog.value), {},
                        { _, category -> selected = category }, { closed.incrementAndGet() })
                }
            }
        }
        compose.onNodeWithText("书源分类").performScrollTo().performClick()
        compose.onNodeWithText("旧分类").assertIsDisplayed()
        compose.mainClock.autoAdvance = false
        try {
            compose.onNodeWithText("旧分类").performClick()
            compose.mainClock.advanceTimeBy(48)
            compose.runOnUiThread {
                catalog.value = DiscoverCatalog(categories = listOf(DiscoverNativeCategory("b", "新分类")))
            }
            compose.mainClock.advanceTimeBy(640)
        } finally {
            compose.mainClock.autoAdvance = true
        }
        compose.waitForIdle()
        assertEquals(1, closed.get())
        assertNull("The original category no longer exists", selected)
        assertEquals(0, calls.get())
    }
}
