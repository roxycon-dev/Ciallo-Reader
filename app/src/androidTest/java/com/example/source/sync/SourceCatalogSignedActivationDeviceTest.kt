package com.example.source.sync

import android.app.Application
import android.util.AtomicFile
import androidx.test.core.app.ApplicationProvider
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
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.runBlocking


/** One installed APK, ephemeral proof of two cryptographically authenticated source revisions. */
@OptIn(ExperimentalEncodingApi::class)
@RunWith(AndroidJUnit4::class)
class SourceCatalogSignedActivationDeviceTest {
    // Generated locally in the test APK process only. Production trusted keys are never used or copied.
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

    @Test fun twoSignedRevisionsChangeThreeExistingNovelParsersWithoutReinstallingApp() = runBlocking {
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
