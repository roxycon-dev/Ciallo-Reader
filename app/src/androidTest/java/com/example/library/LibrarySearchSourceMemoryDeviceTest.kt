package com.example.library

import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.lifecycle.ViewModelStore
import com.example.source.BookSource
import com.example.source.SourceCapabilities
import com.example.source.impl.MangaDexSource
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class LibrarySearchSourceMemoryDeviceTest {
    private val main get() = InstrumentationRegistry.getInstrumentation()
    private val app get() = ApplicationProvider.getApplicationContext<Application>()
    private val persistence get() = LibrarySearchSelectionStore(app)

    @Test fun remembersManualAggregatesAndExactSourceWithCategoryFallback() = runBlocking {
        val prefs = app.getSharedPreferences("library_search_selection", Context.MODE_PRIVATE)
        val before = prefs.getString("last_manual", null)
        val transport = app.getSharedPreferences("book_sources_config", Context.MODE_PRIVATE)
        val activeBefore = transport.getString("active_source_id", null)
        val models = mutableListOf<ViewModelStore>()
        fun newModel(): Pair<LibraryViewModel, ViewModelStore> {
            lateinit var vm: LibraryViewModel
            val owner = ViewModelStore()
            main.runOnMainSync { vm = LibraryViewModel(app); owner.put("library", vm) }
            models += owner
            return vm to owner
        }
        suspend fun until(check: () -> Boolean) = withTimeout(60_000L) {
            while (!check()) delay(30)
        }
        val single = "fixture-search-memory-novel"
        val row = object : BookSource by MangaDexSource(context = app) {
            override val id = single
            override val name = "书库来源记忆夹具"
            override val capabilities = SourceCapabilities(supportOnlineText = true)
        }
        try {
            prefs.edit().putString("last_manual", "broken:typo").commit()
            val (initial, initialStore) = newModel()
            assertTrue(initial.aggregateMode.value)
            assertEquals("comic", initial.aggregateKind.value)
            main.runOnMainSync { initial.pickLibrarySearchAggregate("novel"); initialStore.clear() }
            assertEquals(LibrarySearchSelection.Aggregate("novel"), persistence.load())

            val (aggregate, aggregateStore) = newModel()
            assertTrue(aggregate.aggregateMode.value)
            assertEquals("novel", aggregate.aggregateKind.value)
            main.runOnMainSync {
                val detail = LibraryViewModel(aggregate)
                val detailStore = ViewModelStore()
                detailStore.put("detail", detail)
                detail.requestAggregateSearch("临时标签", textMode = false)
                detailStore.clear()
                aggregateStore.clear()
            }
            assertEquals(LibrarySearchSelection.Aggregate("novel"), persistence.load())

            val (choice, choiceStore) = newModel()
            choice.sourceManager.registerSource(row)
            main.runOnMainSync { choice.selectSource(single, rememberForLibrary = true) }
            until { !choice.searchSelectionPending.value && !choice.aggregateMode.value }
            assertEquals(single, choice.currentSource.value?.id)
            assertEquals(LibrarySearchSelection.Single("novel", single), persistence.load())
            main.runOnMainSync { choiceStore.clear() }

            val (restored, restoredStore) = newModel()
            assertTrue(restored.searchSelectionPending.value)
            // The remembered source is not registered yet. A request cannot hit the default aggregate.
            main.runOnMainSync { restored.aggregateSearch("不得错误分派") }
            assertTrue(restored.searchKeywords.value.isEmpty())
            restored.sourceManager.registerSource(row)
            until { !restored.searchSelectionPending.value && !restored.aggregateMode.value }
            assertEquals(single, restored.currentSource.value?.id)
            assertFalse(restored.autoPromptLibraryLogin.value)
            restored.sourceManager.setSourceEnabled(single, false)
            until { restored.aggregateMode.value && restored.aggregateKind.value == "novel" }
            assertEquals(LibrarySearchSelection.Single("novel", single), persistence.load())
            // Cleanup does not add or remove any real built-in source.
            restored.sourceManager.unregisterSource(single)
            main.runOnMainSync { restoredStore.clear() }
        } finally {
            main.runOnMainSync { models.forEach { it.clear() } }
            val editor = prefs.edit()
            if (before == null) editor.remove("last_manual") else editor.putString("last_manual", before)
            editor.commit()
            val restore = transport.edit().remove("source_enabled_$single")
            if (activeBefore == null) restore.remove("active_source_id") else restore.putString("active_source_id", activeBefore)
            restore.commit()
        }
    }
}
