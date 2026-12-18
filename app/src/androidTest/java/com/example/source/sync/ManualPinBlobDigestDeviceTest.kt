package com.example.source.sync

import android.content.Context
import android.content.ContextWrapper
import androidx.test.core.app.ApplicationProvider
import com.example.source.js.JsSourceRepo
import com.example.source.js.TargetedVeneraCandidate
import com.example.source.js.TargetedVeneraOutcome
import com.example.source.js.TargetedVeneraPin
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File
import java.security.MessageDigest
import java.util.UUID

class ManualPinBlobDigestDeviceTest {
    @Test fun syntheticCommitBindsRawAndWrappedBytes() = runBlocking {
        val app = ApplicationProvider.getApplicationContext<Context>()
        val tmp = File(app.cacheDir, "pin-blob-" + UUID.randomUUID())
        val context = object : ContextWrapper(app) {
            override fun getApplicationContext(): Context = this
            override fun getFilesDir(): File = tmp
        }
        val previous = ManagedSourceCatalogRegistry.current()
        try {
            val cache = File(tmp, "js_sources").apply { check(mkdirs()) }
            val key = "copy_manga"
            val id = "js_" + key
            val otherKey = "copy_manga_multi_accounts"
            val oldFile = File(cache, key + ".js")
            val otherFile = File(cache, otherKey + ".js")
            val oldBytes = script(key, "0.1.0")
            val otherBytes = script(otherKey, "0.1.0")
            oldFile.writeBytes(oldBytes)
            otherFile.writeBytes(otherBytes)
            val selected = row(key, oldFile.name)
            val other = row(otherKey, otherFile.name)
            val index = File(cache, "index.json")
            index.writeText(JSONArray().put(selected).put(other).toString())

            val raw = script(key, "1.0.1")
            val pin = TargetedVeneraPin(id, key, "1".repeat(40), oldFile.name, "1.0.1", digest(raw))
            ManagedSourceCatalogRegistry.install(ManagedSourceCatalog(listOf(
                ManagedSourceEntry(id, "comic", "Receipt fixture", null, null, manualVenera = pin)
            )))
            // Supply only the local fixture: no fetch, source load, or provider execution.
            val result = JsSourceRepo.refreshTargetedCache(context, id, true) { approved ->
                assertEquals(pin, approved)
                TargetedVeneraCandidate(approved.upstreamCommit, approved.upstreamFileName, raw)
            }
            assertEquals(TargetedVeneraOutcome.COMMITTED, result.outcome)

            val marker = "// EASYREADER_RAW_SOURCE_V28\n".encodeToByteArray()
            val expectedWrapped = marker + raw
            val expectedName = "venera_" + digest(expectedWrapped) + ".js"
            val after = JSONArray(index.readText())
            assertEquals(2, after.length())
            val indexedName = after.getJSONObject(0).getString("fileName")
            assertEquals(expectedName, indexedName)
            assertEquals(selected.put("fileName", expectedName).put("version", "1.0.1").toString(),
                after.getJSONObject(0).toString())
            assertEquals(other.toString(), after.getJSONObject(1).toString())

            val wrapped = File(cache, indexedName).readBytes()
            assertArrayEquals(expectedWrapped, wrapped)
            assertEquals(pin.upstreamRawSha256, digest(wrapped.copyOfRange(marker.size, wrapped.size)))
            assertArrayEquals(oldBytes, oldFile.readBytes())
            assertArrayEquals(otherBytes, otherFile.readBytes())
        } finally {
            ManagedSourceCatalogRegistry.install(previous ?: ManagedSourceCatalog(emptyList()))
            tmp.deleteRecursively()
        }
        Unit
    }

    private fun row(key: String, fileName: String): JSONObject = JSONObject()
        .put("key", key).put("fileName", fileName).put("version", "0.1.0").put("extra", key)

    private fun script(key: String, version: String): ByteArray = """
        class ReceiptFixture extends ComicSource {
          name = "Receipt fixture";
          key = "$key";
          version = "$version";
          search = { load: async () => ({ comics: [], maxPage: 1 }) };
        }
    """.trimIndent().encodeToByteArray()

    private fun digest(bytes: ByteArray): String = MessageDigest.getInstance("SHA-256")
        .digest(bytes).joinToString("") { "%02x".format(it.toInt() and 0xff) }
}
