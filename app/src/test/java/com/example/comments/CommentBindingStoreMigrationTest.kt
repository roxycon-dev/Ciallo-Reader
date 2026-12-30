package com.example.comments

import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [34])
class CommentBindingStoreMigrationTest {
    @get:Rule val directory = TemporaryFolder()

    @Test fun readsV1LazilyAndWritesRoundTrippableV2() = runBlocking {
        val file = directory.root.resolve("bindings.json")
        val legacy = """[{"localBookKey":"local","providerId":"qidian","providerName":"起点",
            "remoteBookId":"1","remoteBookTitle":"书","manual":true,"updatedAtMs":20,"future":"ignore"}]"""
        file.writeText(legacy)
        val store = CommentBindingStore(file) { 30L }
        val original = checkNotNull(store.getSet("local"))
        assertEquals(CommentBindingMode.AGGREGATE, original.mode)
        assertEquals("qidian", original.activeProviderId)
        assertEquals(0L, original.discoveredAt)
        assertEquals(20L, original.sources.single().boundAt)
        assertTrue(original.sources.single().manual)
        assertEquals(legacy, file.readText())
        store.upsertSource(CommentSourceBinding("local", "douban", "豆瓣", "2", "书", scope = SourceScope.BOOK_REVIEW))
        store.setMode("local", CommentBindingMode.SINGLE, "douban")
        val after = checkNotNull(store.getSet("local"))
        assertEquals(2, JSONArray(file.readText()).getJSONObject(0).getInt("schemaVersion"))
        assertEquals(after, CommentBindingStore(file).getSet("local"))
        assertEquals(listOf("douban"), after.effective(true).map { it.providerId })
        store.removeSource("local", "qidian")
        assertEquals(setOf("qidian"), CommentBindingStore(file).getSet("local")?.excludedProviderIds)
    }

    @Test fun recoversCorruptFileAndKeepsBackupAfterMutation() = runBlocking {
        val file = directory.root.resolve("bindings.json")
        val corrupt = "[{unclosed"
        file.writeText(corrupt)
        val store = CommentBindingStore(file)
        assertNull(store.getSet("local"))
        assertEquals(corrupt, directory.root.resolve("bindings.json.bak").readText())
        store.save(CommentSourceBinding("local", "qidian", "起点", "1", "书"))
        assertEquals("qidian", CommentBindingStore(file).get("local")?.providerId)
        assertEquals(corrupt, directory.root.resolve("bindings.json.bak").readText())
    }

    @Test fun v2IgnoresUnknownKeysAndCommitsPerSourceChanges() = runBlocking {
        val file = directory.root.resolve("bindings.json")
        file.writeText("""[{"schemaVersion":2,"localBookKey":"local","sources":[
            {"providerId":"qidian","remoteBookId":"1","future":123},{"providerId":"weread","remoteBookId":"2"}],
            "excludedProviderIds":["douban"],"future":true}]""")
        val store = CommentBindingStore(file)
        store.updateSourceChapterOffset("local", "weread", -2)
        store.setSourceDisabled("local", "qidian", true)
        val set = checkNotNull(store.getSet("local"))
        assertEquals(setOf("douban"), set.excludedProviderIds)
        assertEquals(-2, set.chapterScoped().single().chapterOffset)
        assertEquals("weread", set.primaryBinding()?.providerId)
    }
}
