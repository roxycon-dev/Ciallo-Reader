package com.example.source.js

import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Real repository staging, persistence, startup and worker reload. No network or user data. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class JsRepositorySnapshotTest {
    private val app: Context get() = ApplicationProvider.getApplicationContext()
    private val folder get() = File(app.filesDir, "js_sources")
    private val index get() = File(folder, "index.json")
    private val bundled = setOf("aimanhua", "bilimanga", "nineteen", "pufei", "vomic", "xipi")
    private val dynamic = setOf(
        "copy_manga", "copy_manga_multi_accounts", "picacg", "nhentai", "wnacg", "ehentai",
        "jm", "hitomi", "comick", "manwaba", "goda", "mxs", "manhuaren", "hcomic", "hot_manga", "mycomic"
    )

    private fun manifest(vararg keys: String, revision: String = "1") = JSONArray().apply {
        keys.forEach { key ->
            put(JSONObject().put("key", key).put("name", key).put("fileName", "$key-$revision.js").put("version", revision))
        }
    }.toString()

    private fun sample(key: String, version: String = "1") = JsSourceRepo.ValidatedScript("""
        class OfflineFixture extends ComicSource {
            key = "$key";
            name = "Fixture";
            version = "$version";
            search = {load: async () => ({comics: []})};
            comic = {loadInfo: async () => ({title: "Fixture"}), loadEp: async () => ({images: []})};
        }
    """.trimIndent(), version)

    private suspend fun cached(adult: Boolean = true) =
        JsSourceRepo.loadCached(app, adult).associate { it.sourceKey to it.version }

    @Test fun allCatalogKeysAndBundledFallbackSurviveRestartWithoutReservedDuplicates() = runBlocking {
        val keys = dynamic + bundled + setOf("manga_dex", "komga", "ikmmh", "ccc")
        val installed = JsSourceRepo.installSnapshot(app, manifest(*keys.toTypedArray()), true) {
            assertTrue(it.key in dynamic)
            sample(it.key)
        }
        assertEquals(dynamic + bundled, installed.map { it.sourceKey }.toSet())
        assertEquals(22, installed.size)
        assertEquals(dynamic + bundled, cached().keys)
        assertEquals((dynamic - JsSourceRepo.ADULT_KEYS) + bundled, cached(false).keys)
        assertFalse(JsSourceRepo.needsRepair(app, true))
    }

    @Test fun aPartialRefreshKeepsTheRealOldVersionAndRetriesFailures() = runBlocking {
        JsSourceRepo.installSnapshot(app, manifest("goda", "mycomic", "old"), true) { sample(it.key) }
        val second = manifest("goda", "mycomic", "new", revision = "2")
        val installed = JsSourceRepo.installSnapshot(app, second, true) {
            if (it.key == "goda") sample(it.key, "2") else null
        }
        assertEquals(mapOf("goda" to "2", "mycomic" to "1"),
            installed.filterNot { it.sourceKey in bundled }.associate { it.sourceKey to it.version })
        assertEquals(installed.associate { it.sourceKey to it.version }, cached())
        assertTrue(JsSourceRepo.needsRepair(app, true))
        JsSourceRepo.installSnapshot(app, second, true) { sample(it.key, "2") }
        assertEquals("2", cached()["mycomic"])
        assertEquals("2", cached()["new"])
        assertFalse(JsSourceRepo.needsRepair(app, true))
    }

    @Test fun aBrokenIndexOrAllFailedDownloadsDoNotReplaceTheWorkingCopy() = runBlocking {
        JsSourceRepo.installSnapshot(app, manifest("goda"), true) { sample(it.key) }
        val original = index.readText()
        val bad = listOf("[]", "null", "{", """[null]""", manifest("bad", "bad"),
            manifest("import_" + "a".repeat(32)), manifest("bad").replace("bad-1.js", "../bad.js"),
            manifest("one", "two").replace("two-1.js", "one-1.js"))
        for (json in bad) {
            assertTrue(JsSourceRepo.installSnapshot(app, json, true) { fail("invalid index reached download"); null }.isEmpty())
        }
        assertTrue(JsSourceRepo.installSnapshot(app, manifest("goda"), true) { null }.isEmpty())
        assertTrue(JsSourceRepo.installSnapshot(app, manifest("goda"), true) { sample("wrong") }.isEmpty())
        assertTrue(JsSourceRepo.installSnapshot(app, manifest("goda"), true) {
            JsSourceRepo.ValidatedScript("<html>" + " ".repeat(2000), "2")
        }.isEmpty())
        assertEquals(original, index.readText())
        assertEquals("1", cached()["goda"])
    }

    @Test fun cancellationPropagatesWithoutPublishingAPartialSnapshot() = runBlocking {
        JsSourceRepo.installSnapshot(app, manifest("goda"), true) { sample(it.key) }
        val before = index.readText()
        try {
            JsSourceRepo.installSnapshot(app, manifest("goda", "other"), true) {
                if (it.key == "other") throw CancellationException("fixture")
                sample(it.key, "2")
            }
            fail("Cancellation must not look like a successful update")
        } catch (_: CancellationException) { }
        assertEquals(before, index.readText())
        assertEquals("1", cached()["goda"])
    }

    @Test fun damagedBytesCannotMasqueradeAsAValidNewScript() = runBlocking {
        JsSourceRepo.installSnapshot(app, manifest("goda", "manwaba"), true) { sample(it.key) }
        val name = JSONArray(index.readText()).getJSONObject(0).getString("fileName")
        File(folder, name).appendText("\n// synthetic corruption")
        assertTrue(JsSourceRepo.needsRepair(app, true))
        assertEquals(bundled + "manwaba", cached().keys)
        JsSourceRepo.installSnapshot(app, manifest("goda", "manwaba"), true) { sample(it.key) }
        assertEquals(bundled + setOf("goda", "manwaba"), cached().keys)
        assertFalse(JsSourceRepo.needsRepair(app, true))
    }

    @Test fun aFilteredUpdateDoesNotLoseHiddenEntriesOrClaimTheirNewVersion() = runBlocking {
        val first = manifest("goda", "picacg")
        JsSourceRepo.installSnapshot(app, first, true) { sample(it.key) }
        val visible = JsSourceRepo.installSnapshot(app, manifest("goda", "picacg", revision = "2"), false) {
            assertNotEquals("picacg", it.key)
            sample(it.key, "2")
        }
        assertFalse(visible.any { it.sourceKey == "picacg" })
        assertEquals("1", cached()["picacg"])
        assertEquals("2", cached()["goda"])
        assertFalse(JsSourceRepo.needsRepair(app, false))
        assertTrue(JsSourceRepo.needsRepair(app, true))
    }

    @Test fun emptyCacheAndMalformedLocalIndexStillExposeBundledAdapters() = runBlocking {
        assertEquals(bundled, cached().keys)
        folder.mkdirs()
        index.writeText("[{")
        assertEquals(bundled, cached().keys)
        assertTrue(JsSourceRepo.needsRepair(app, true))
    }
}
