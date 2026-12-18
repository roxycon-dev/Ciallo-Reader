package com.example.source.sync

import android.content.Context
import android.content.ContextWrapper
import androidx.test.core.app.ApplicationProvider
import com.example.source.js.*
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Test
import java.io.File

class ManualPinsDeviceTest {
    @Test fun repositoryRevisions() = runBlocking {
        val app = ApplicationProvider.getApplicationContext<Context>()
        val input = File(app.filesDir, "manual-qa")
        val tmp = File(app.cacheDir, "pins-" + java.util.UUID.randomUUID())
        val context = object : ContextWrapper(app) {
            override fun getApplicationContext(): Context = this
            override fun getFilesDir() = tmp
        }
        val cache = File(tmp, "js_sources").apply { mkdirs() }
        val index = File(cache, "index.json")
        val keys = listOf("copy_manga", "copy_manga_multi_accounts", "goda", "comick", "manwaba")
        val rows = JSONArray()
        for (k in keys + "local_test") {
            File(cache, "$k.js").writeText("class Fixture extends ComicSource {\n key = '$k'\n version = '0.1.0'\n search = {}\n}")
            rows.put(JSONObject().put("key",k).put("fileName","$k.js").put("version","0.1.0").put("extra",k))
        }
        index.writeText(rows.toString())
        val verifier = SourceCatalogVerifier(engine=2, schema=2, decodeSources=ManagedSourceCatalogDecoder::decodeV2)
        val store = SourceCatalogStore(AndroidSourceCatalogStorage(File(tmp,"store")),verifier) { a,b -> b.preservesIdsFrom(a) }
        var wire = ByteArray(0)
        val backend = ManagedRuntimeCatalogBackend(store, SourceCatalogFetcher { wire })
        val previous = ManagedSourceCatalogRegistry.current()
        try {
            for (rev in 1..2) {
                val old = index.readText()
                wire = File(input,"r$rev.json").readBytes()
                check(backend.refresh { true }!!.changed)
                check(old == index.readText())
                for (k in keys) {
                    val id = "js_$k"
                    val entry = ManagedSourceCatalogRegistry.current()!!.sources.single { it.id == id }
                    val pin = checkNotNull(entry.manualVenera)
                    suspend fun update(action: Boolean, corrupt: Boolean = false) =
                        JsSourceRepo.refreshTargetedCache(context, id, action) {
                            check(action && !entry.paused && it == pin)
                            val file = if (rev == 1) "copy_manga.old.js" else "$k.js"
                            val raw = if (corrupt) byteArrayOf(1) else File(input,file).readBytes()
                            TargetedVeneraCandidate(it.upstreamCommit,it.upstreamFileName,raw)
                        }.outcome
                    check(update(false) == TargetedVeneraOutcome.NOT_EXPLICIT)
                    if (entry.paused) {
                        check(rev == 1 && k != "copy_manga" && update(true) == TargetedVeneraOutcome.NO_APPROVED_PIN)
                        continue
                    }
                    val before = index.readText()
                    check(update(true,true) == TargetedVeneraOutcome.PIN_MISMATCH && index.readText() == before)
                    val result = update(true)
                    check(result == TargetedVeneraOutcome.COMMITTED) { "$id $result" }
                    val after = JSONArray(index.readText())
                    val prior = JSONArray(before)
                    for (i in 0 until prior.length()) {
                        val row = after.getJSONObject(i)
                        if (row.getString("key") != k) check(row.toString() == prior.getJSONObject(i).toString())
                        else check(row.getString("extra") == k && row.getString("version") == pin.explicitAstVersion)
                    }
                    val loaded = JsSourceRepo.loadCached(context,true).single { it.id == id }
                    check(loaded.version == pin.explicitAstVersion)
                    android.util.Log.i("ManualPins","rev=$rev $k loaded=${loaded.version} preserved=true")
                }
            }
            val good = wire
            wire = JSONObject(String(good)).apply {
                put("revision",3)
                val sources = getJSONArray("sources")
                (0 until sources.length()).map { sources.getJSONObject(it) }.first { it.has("manualVenera") }
                    .getJSONObject("manualVenera").put("url","https://example.invalid/")
            }.toString().toByteArray()
            runCatching { backend.refresh { true } }
            check(store.current()!!.document.contentEquals(good))
        } finally {
            previous?.let(ManagedSourceCatalogRegistry::install)
        }
        Unit
    }
}
