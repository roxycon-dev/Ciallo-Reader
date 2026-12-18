package com.example.source.sync

import android.app.Application
import android.util.AtomicFile
import androidx.test.core.app.ApplicationProvider
import com.example.source.BookSource
import com.example.source.SearchRule
import com.example.source.SourceConfig
import com.example.source.SourceManager
import com.example.source.SourceSortMode
import com.example.source.impl.JsonBookSource
import com.example.source.storage.SharedPreferencesSourceStorage
import com.example.source.SourceResult
import com.example.source.impl.WebNovelSite
import com.example.source.impl.WebNovelSource
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import java.io.File
import java.security.KeyPairGenerator
import java.security.Signature
import java.util.UUID
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@OptIn(ExperimentalEncodingApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class SourceCatalogSignedActivationTest {
    // Generated for this test JVM only. Production trusted keys are never used or copied.
    private val verifier = SourceCatalogVerifier(
        mapOf(KEY_ID to fixtureKey.public), decodeSources = ManagedSourceCatalogDecoder::decode
    )
    private val context get() = ApplicationProvider.getApplicationContext<Application>()
    private fun sources(catalog: String = ".catalog-v1 a[href]", reader: String = "#reader-v1") =
        """[{"id":"sudugu","kind":"novel","title":"速读谷","publicHtml":{"catalog":"$catalog","reader":"$reader"}},{"id":"fixture","kind":"comic","title":"合成"}]"""

    private fun envelope(revision: Int, members: String = sources(), engine: Int = 1): ByteArray {
        val payload = """{"schema":1,"channel":"stable","revision":$revision,"minEngine":$engine,"maxEngine":$engine,"sources":$members}"""
            .toByteArray(Charsets.UTF_8)
        val signature = Signature.getInstance("SHA256withRSA").run {
            initSign(fixtureKey.private)
            update("CIALLO-SOURCES-V1\n".toByteArray(Charsets.US_ASCII))
            update(payload)
            sign()
        }
        val payloadText = Base64.Default.encode(payload)
        val signatureText = Base64.Default.encode(signature)
        return """{"format":1,"keyId":"$KEY_ID","payload":"$payloadText","signature":"$signatureText"}"""
            .toByteArray(Charsets.UTF_8)
    }

    private fun fixtureFile() = File(context.noBackupFilesDir, "fixture-catalog-" + UUID.randomUUID())

    @Test fun trustedEnvelopeMustStillPassRealSourceSchemaBeforeExistingStateCanBeReplaced() {
        val file = fixtureFile()
        try {
            val store = SourceCatalogStore(AndroidSourceCatalogStorage(file), verifier)
            assertTrue(store.install(envelope(1)).changed)
            val original = file.readBytes()
            val forbidden = listOf(
                "duplicate ID" to """[{"id":"sudugu","kind":"novel","title":"A"},{"id":"sudugu","kind":"novel","title":"B"}]""",
                "dynamic executable" to """[{"id":"sudugu","kind":"novel","title":"A","script":"console.log('fixture')"}]""",
                "wrong kind" to """[{"id":"sudugu","kind":"binary","title":"A"}]""",
                "unsafe ID" to """[{"id":"../source","kind":"novel","title":"A"}]""",
                "reserved ID" to """[{"id":"all","kind":"novel","title":"A"}]""",
                "import namespace collision" to """[{"id":"js_import_fixture","kind":"comic","title":"A"}]""",
                "selector for nonallowlisted metadata-only source" to
                    """[{"id":"fixture","kind":"novel","title":"A","publicHtml":{"reader":"#reader"}}]""",
                "unknown credential field" to
                    """[{"id":"sudugu","kind":"novel","title":"A","publicHtml":{"login":"https://example.invalid"}}]""",
                "wildcard reader" to sources(reader = "body *"),
                "unsupported CSS pseudo selector" to sources(reader = "#reader:contains(secret)"),
                "unscoped reader" to sources(reader = "div"),
                "catalog selector lacks href" to sources(catalog = ".catalog a"),
                "empty catalog" to "[]"
            )
            forbidden.forEach { (label, contents) ->
                val failure = assertThrows(label, SourceCatalogRejected::class.java) {
                    store.install(envelope(2, contents))
                }
                assertEquals(label, SourceCatalogRejectReason.INVALID_SOURCES, failure.reason)
                assertArrayEquals(label, original, file.readBytes())
                assertEquals(label, 1, SourceCatalogStore(AndroidSourceCatalogStorage(file), verifier).current()?.revision)
            }
            val incompatible = assertThrows(SourceCatalogRejected::class.java) {
                store.install(envelope(3, engine = 2))
            }
            assertEquals(SourceCatalogRejectReason.INCOMPATIBLE, incompatible.reason)
            assertArrayEquals(original, file.readBytes())
        } finally {
            AtomicFile(file).delete()
        }
    }

    @Test fun verifiedSelectorChangesWithoutReplacingSourceIdentityOrderingOptOutOrCustomRegistration() = runTest {
        val file = fixtureFile()
        try {
            val prefs = SharedPreferencesSourceStorage(context)
            val sourceManager = SourceManager(prefs)
            sourceManager.initialize()
            fun localSource(id: String, custom: Boolean = false): BookSource = JsonBookSource(SourceConfig(
                id = id, name = "Fixture $id", baseUrl = "https://example.invalid",
                search = SearchRule(url = "https://example.invalid/?q={keyword}", listPath = "items"),
                isCustom = custom
            ))
            val source = localSource("sudugu")
            val disabled = localSource("fixture")
            val custom = localSource("localfixture", true)
            val importedRaw =
                """{"id":"localfixture","name":"Fixture localfixture","baseUrl":"https://example.invalid","search":{"url":"https://example.invalid/?q={keyword}","listPath":"items"}}"""
            sourceManager.registerSource(source)
            sourceManager.registerSource(disabled)
            sourceManager.registerCustomSource(custom, importedRaw)
            sourceManager.setSourceEnabled(disabled.id, false)
            sourceManager.saveCustomOrder(listOf(custom.id, source.id, disabled.id))
            sourceManager.setSortMode(SourceSortMode.CUSTOM)
            sourceManager.setActiveSource(source.id)
            val before = sourceManager.allSources.value.map { it.id }
            val originalSettings = prefs.getSourceStates()

            fun reopened() = SourceCatalogStore(AndroidSourceCatalogStorage(file), verifier)
            val store = reopened()
            val first = store.install(envelope(1)).catalog
            ManagedSourceCatalogRegistry.install(first.sources)
            assertEquals("#reader-v1", ManagedSourceCatalogRegistry.currentPublicHtml(source.id)?.reader)
            val changed = store.install(envelope(2, sources(reader = "#reader-v2")))
            assertTrue(changed.changed)
            ManagedSourceCatalogRegistry.install(changed.catalog.sources)
            assertEquals("#reader-v2", ManagedSourceCatalogRegistry.currentPublicHtml(source.id)?.reader)
            assertNull(ManagedSourceCatalogRegistry.currentPublicHtml(custom.id))
            assertSame(source, sourceManager.activeSource.value)
            assertSame(source, sourceManager.getSource(source.id))
            assertSame(custom, sourceManager.getSource(custom.id))
            assertFalse(sourceManager.isSourceEnabled(disabled.id))
            assertEquals(before, sourceManager.allSources.value.map { it.id })
            assertEquals(originalSettings, prefs.getSourceStates())
            assertEquals(importedRaw, prefs.getCustomSourceJsons()[custom.id])
            assertFalse(reopened().install(envelope(2, sources(reader = "#reader-v2"))).changed)

            // Simulate uncommitted bytes left after a process interruption on platform AtomicFile.
            AtomicFile(file).startWrite().use { torn ->
                torn.write(byteArrayOf(1, 2, 3))
                torn.fd.sync()
            }
            val recovered = reopened().current()
            assertEquals(2, recovered?.revision)
            ManagedSourceCatalogRegistry.install(requireNotNull(recovered).sources)
            assertEquals("#reader-v2", ManagedSourceCatalogRegistry.currentPublicHtml(source.id)?.reader)

            val afterRestart = SourceManager(SharedPreferencesSourceStorage(context))
            afterRestart.initialize()
            afterRestart.registerSource(source)
            afterRestart.registerSource(disabled)
            assertEquals(source.id, afterRestart.activeSource.value?.id)
            assertEquals(before, afterRestart.allSources.value.map { it.id })
            assertFalse(afterRestart.isSourceEnabled(disabled.id))
            assertTrue(afterRestart.isCustomSource(custom.id))
        } finally {
            AtomicFile(file).delete()
        }
    }


    @Test fun twoSignedRevisionsChangeThreeExistingNovelParsersWithoutReinstallingApp() = runTest {
        data class Scenario(val site: WebNovelSite, val book: String, val chapter: String)
        val cases = listOf(
            Scenario(WebNovelSite.SUDUGU, "/100/", "/100/200.html"),
            Scenario(WebNovelSite.BIQUGE_CO, "/book/42/", "/read/42/77.html"),
            Scenario(WebNovelSite.DINGDIAN888, "/xiaoshuo/42/", "/zhangjie/42/77.html")
        )
        val file = fixtureFile()
        fun rules(suffix: String) = cases.joinToString(",", "[", "]") { (site) ->
            val id = site.sourceId
            """{"id":"$id","kind":"novel","title":"QA $id","publicHtml":{"catalog":"#list-$suffix a[href]","reader":"#reader-$suffix"}}"""
        }
        try {
            val store = SourceCatalogStore(AndroidSourceCatalogStorage(file), verifier)
            val liveSources = cases.map { (site, book, chapter) ->
                val client = OkHttpClient.Builder().addInterceptor { chain ->
                    val request = chain.request()
                    assertEquals("GET", request.method)
                    assertEquals(site.host, request.url.host)
                    assertNull(request.header("Cookie"))
                    assertNull(request.header("Authorization"))
                    val markup = when (request.url.encodedPath) {
                        book -> """<section id="list-first"><a href="$chapter">Old title</a></section>
                                      <section id="list-second"><a href="$chapter">New title</a></section>"""
                        chapter -> """<article id="reader-first"><p>Old fixture paragraph.</p></article>
                                          <article id="reader-second"><p>New fixture paragraph.</p></article>"""
                        else -> error("Unrecognized synthetic request")
                    }
                    Response.Builder().request(request).protocol(Protocol.HTTP_1_1)
                        .code(200).message("Fixture")
                        .body(markup.toResponseBody("text/html; charset=utf-8".toMediaType())).build()
                }.build()
                WebNovelSource(context, site, client = client, managedClientForTest = client)
            }
            val layouts = listOf("first" to "Old", "second" to "New")
            layouts.forEachIndexed { step, (layout, expected) ->
                val result = store.install(envelope(step + 1, rules(layout)))
                assertTrue(result.changed)
                assertEquals(3, result.catalog.sources.appliedRuleCount)
                ManagedSourceCatalogRegistry.install(result.catalog.sources)
                cases.zip(liveSources).forEach { (case, source) ->
                    assertEquals(case.site.sourceId, source.id)
                    val chapters = (source.getChapters(case.book) as SourceResult.Success).data
                    assertEquals(case.chapter, chapters.single().id)
                    assertEquals("$expected title", chapters.single().title)
                    val content = (source.getChapterText(case.chapter) as SourceResult.Success).data
                    assertEquals("$expected fixture paragraph.", content)
                }
            }
            assertFalse(store.install(envelope(2, rules("second"))).changed)
            val error = assertThrows(SourceCatalogRejected::class.java) {
                store.install(envelope(1, rules("first")))
            }
            assertEquals(SourceCatalogRejectReason.ROLLBACK, error.reason)
        } finally {
            AtomicFile(file).delete()
        }
    }
    private companion object {
        const val KEY_ID = "stable-rsa-2026-01"
        val fixtureKey = KeyPairGenerator.getInstance("RSA").apply { initialize(3072) }.generateKeyPair()
    }
}
