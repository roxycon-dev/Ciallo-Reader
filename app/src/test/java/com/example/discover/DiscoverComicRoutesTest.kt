package com.example.discover

import android.content.Context
import androidx.lifecycle.viewModelScope
import androidx.test.core.app.ApplicationProvider
import com.example.source.SearchBook
import com.example.source.SourceManager
import com.example.source.SourceResult
import com.example.source.js.JsDiscoverAdapter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@OptIn(ExperimentalCoroutinesApi::class)
class DiscoverComicRoutesTest {
    private val home = DiscoverFeed("explore:0", "首页")
    private val week = DiscoverFeed("ranking:-week", "週排行", "ranking", "热门")
    private val current = DiscoverFeed("part:0:abcd", "编辑推荐", "recommend")
    private val base = DiscoverCatalog(feeds = listOf(home, week), declared = true)

    @Test fun directRankingAndObservedPartRetainSeparateRoutesAndUntrustedFieldsAreIgnored() {
        val catalog = JsDiscoverAdapter.catalog(JSONObject("""{
            "feeds":[{"id":"explore:0","label":"首页"},
                {"id":"ranking:-week","label":"週排行","kind":"ranking","range":"热门","legacyId":"explore:3"},
                {"id":"part:0:abcd","label":"编辑推荐","kind":"recommend"},
                {"id":"ranking:-week","label":"duplicate"},{"id":null,"label":"missing"},
                {"id":"broken","label":" "},null],"refreshedParts":"part:0:"}"""))
        assertEquals(3, catalog.feeds.size)
        assertEquals("part:0:", catalog.refreshedParts)
        assertNull(JsDiscoverAdapter.catalog(JSONObject("""{"refreshedParts":"part:"}""")).refreshedParts)
        val menu = comicDiscoverMenu(catalog, DiscoverDimension.UPDATES, "最新", "explore:3", null)!!
        assertEquals(DiscoverDimension.RANKING, menu.active.dimension)
        assertEquals("ranking:-week", menu.active.choices[menu.choiceIndex].feedId)
        assertEquals("热门", menu.active.choices[menu.choiceIndex].range)
        assertTrue(menu.tabs.first().hasPicks)
        assertEquals(listOf(home.id, current.id), menu.tabs.first().choices.map { it.feedId })
    }

    @Test fun aDirectoryOnlyLosesSectionsWhenTheirOwnHomepageRefreshes() {
        val previous = base.copy(feeds = listOf(home, week, current, DiscoverFeed("explore:1", "首页二"),
            DiscoverFeed("part:1:bbbb", "新作", "ranking", "新作")),
            categories = listOf(DiscoverNativeCategory("dynamic:0:feed", "冒险")),
            capabilities = mapOf("ranking" to listOf("热门", "新作")))
        val next = base.copy(feeds = base.feeds + DiscoverFeed("explore:1", "首页二"),
            capabilities = mapOf("ranking" to listOf("热门")), dynamicCategories = true)
        val interim = next.withDirectory(previous)
        assertTrue(interim.feeds.contains(current))
        assertEquals(previous.categories, interim.categories)
        val refreshed = next.copy(refreshedParts = "part:0:").withDirectory(interim)
        assertFalse(refreshed.feeds.contains(current))
        assertTrue(refreshed.feeds.any { it.id == "part:1:bbbb" })
        assertEquals(listOf("热门", "新作"), refreshed.ranges(DiscoverDimension.RANKING))
        assertTrue(next.withDirectory(previous, resolvedGenres = true).categories.isEmpty())
    }

    @Test fun updateOnlyHasNoInventedRecommendationOrRankingAndClickChartIsReachable() {
        val only = base.copy(feeds = listOf(DiscoverFeed("explore:0", "最新更新", "updates", "最新")),
            capabilities = mapOf("updates" to listOf("最新")))
        val menu = comicDiscoverMenu(only, DiscoverDimension.RANKING, "热门", "native", null)!!
        assertEquals(DiscoverDimension.UPDATES, menu.tabs.single().dimension)
        assertEquals("explore:0", menu.active.choices.single().feedId)
        val withClicks = only.copy(feeds = only.feeds + DiscoverFeed("explore:1", "点击周榜", "clicks"))
        val selected = comicDiscoverMenu(withClicks, DiscoverDimension.UPDATES, "最新", "explore:1", null)!!
        assertEquals(DiscoverDimension.RANKING, selected.active.dimension)
        assertEquals("点击周榜", selected.active.choices.single().label)
    }

    @Test fun explicitRangesSurviveHomeGroupsAndDuplicateLabelsAreDistinguishable() {
        val mixed = base.copy(explicit = true, dated = true,
            capabilities = mapOf("updates" to listOf("最新"), "ranking" to listOf("热门", "飙升", "新作", "完结")),
            feeds = listOf(home, DiscoverFeed("part:0:cc", "完结", "ranking", "完结")))
        val menu = comicDiscoverMenu(mixed, DiscoverDimension.RANKING, "完结", null, null)!!
        assertEquals(5, menu.active.choices.size)
        assertEquals(5, menu.active.choices.map { it.label }.distinct().size)
        assertNull(menu.active.choices[menu.choiceIndex].feedId)
        val dates = menu.tabs.single { it.dimension == DiscoverDimension.UPDATES }
        assertEquals(DiscoverDimension.UPDATES.ranges, dates.choices.map { it.range })
    }

    @Test fun aggregateRecommendationsSkipUpdateOnlyAndDisabledSourcesAndGenreNeverReplacesNamedRank() {
        val main = UnconfinedTestDispatcher()
        Dispatchers.setMain(main)
        var model: DiscoverViewModel? = null
        try {
            runTest(main) {
                val manager = SourceManager()
                val store = DiscoverStore(ApplicationProvider.getApplicationContext<Context>())
                store.prefs.edit().clear().putBoolean("cache", false).apply()
                val calls = mutableListOf<Pair<String, DiscoverQuery>>()
                fun fixture(key: String, directory: DiscoverCatalog) = object : DiscoverUiTest.FixtureSource(key) {
                    override suspend fun discoverCatalog(resolveDynamic: Boolean) = SourceResult.Success(directory)
                    override suspend fun discover(query: DiscoverQuery): SourceResult<DiscoverPage> {
                        calls += id to query
                        return SourceResult.Success(DiscoverPage(listOf(DiscoverEntry(SearchBook(id, id, id, "")))))
                    }
                }
                val picks = base.copy(feeds = listOf(current, week),
                    categories = listOf(DiscoverNativeCategory("adventure", "冒险")))
                manager.registerSource(fixture("select", picks))
                manager.registerSource(fixture("off", picks), defaultEnabled = false)
                manager.registerSource(fixture("dates", base.copy(feeds = listOf(DiscoverFeed("today", "最近更新", "updates")))))
                val vm = DiscoverViewModel(manager, store).also { model = it }
                vm.configure("aggregate", DiscoverDimension.UPDATES, "最新", "native")
                assertEquals(listOf("select"), calls.map { it.first })
                assertTrue("dates" in vm.state.value.notices)
                vm.configure("select", DiscoverDimension.RANKING, "热门", week.id, standardCategories = setOf("adventure"))
                assertEquals(week.id, calls.last().second.feedId)
                assertTrue(calls.last().second.categoryIds.isEmpty())
            }
        } finally {
            model?.viewModelScope?.cancel()
            Dispatchers.resetMain()
        }
    }
}
