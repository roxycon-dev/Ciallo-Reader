package com.example.source.zlibrary

import android.content.Context
import com.example.library.ZLibraryNodeConfig
import com.example.library.ZLibraryNodeManager
import com.example.source.SourceResult
import com.example.source.sync.ManagedNativeNovel
import com.example.source.sync.ManagedSourceCatalog
import com.example.source.sync.ManagedSourceCatalogRegistry
import com.example.source.sync.ManagedSourceEntry
import org.junit.After
import org.junit.experimental.categories.Category
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.runTest
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class ZLibraryEndpointProviderTest {

    private lateinit var context: Context
    private lateinit var credentialStorage: ZLibraryCredentialStorage
    private lateinit var endpointProvider: ZLibraryEndpointProvider

    private var previousSelection = ""
    private val probed = mutableListOf<String>()

    @Before
    fun setUp() {
        previousSelection = ZLibraryNodeConfig.domain
        ZLibraryNodeConfig.domain = ""
        context = ApplicationProvider.getApplicationContext()
        credentialStorage = ZLibraryCredentialStorage(context.getSharedPreferences("credential-test", android.content.Context.MODE_PRIVATE))
        endpointProvider = ZLibraryEndpointProvider(context, credentialStorage)
        endpointProvider.invalidateCache()
        endpointProvider.setCustomEndpoint(null)
    }

    @After fun restoreSelection() {
        if (::endpointProvider.isInitialized) {
            endpointProvider.setCustomEndpoint(null)
            endpointProvider.invalidateCache()
        }
        ZLibraryNodeConfig.domain = previousSelection
    }

    @Test
    fun testCacheValidReturnsCachedEndpoint() = runTest {
        endpointProvider.useEndpointFixture { probed += it }
        val testEndpoint = "cached-zlib.example"
        endpointProvider.saveCache(testEndpoint)

        val resolved = endpointProvider.getEndpoint()
        assertNotNull(resolved)
        assertEquals(testEndpoint, resolved)
        assertEquals(listOf(testEndpoint), probed)
    }

    @Test
    fun testCustomEndpointTakesPrecedence() = runTest {
        endpointProvider.useEndpointFixture { probed += it }
        endpointProvider.saveCache("cached-zlib.example")
        val custom = "custom-zlib.example"
        endpointProvider.setCustomEndpoint(custom)

        val resolved = endpointProvider.getEndpoint()
        assertNotNull(resolved)
        assertEquals(custom, resolved)
        assertEquals(listOf(custom), probed)
        endpointProvider.setCustomEndpoint(null)
    }

    @Test
    fun testZLibrarySourceUnauthenticatedSearchDoesNotRequireLogin() = runTest {
        val node = ZLibraryNodeManager.DEFAULT_NODE
        val bookPath = "/book/1234/deadbeef/synthetic-book"
        val body = """
            <z-bookcard href="$bookPath">
              <div slot="title">Synthetic Kotlin Book</div>
              <div slot="author">Fixture Author</div>
            </z-bookcard>
        """.trimIndent()
        val requests = mutableListOf<String>()
        // Exercise the public guest search path without any DNS, login or live service.
        val transport = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            assertTrue(request.url.isHttps)
            assertEquals(node, request.url.host)
            assertNull(request.header("Cookie"))
            assertNull(request.header("Authorization"))
            requests += request.url.encodedPath
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1)
                .code(200).message("fixture")
                .body(body.toResponseBody("text/html; charset=utf-8".toMediaType())).build()
        }.build()

        val previous = ManagedSourceCatalogRegistry.current()
        val rule = ManagedNativeNovel.decode("zlibrary", mapOf("detailTitle" to "h1.book-title"))
        try {
            ManagedSourceCatalogRegistry.install(ManagedSourceCatalog(listOf(
                ManagedSourceEntry("zlibrary", "ebook", "Z-Library", null, null, nativeNovel = rule, scoped = true)
            )))
            val source = ZLibrarySource(context, credentialStorage, managedMetadataClient = transport,
                managedSelectedNode = { node })
            assertFalse(source.isLoggedIn())
            val result = source.search("Kotlin")
            assertTrue("$result", result is SourceResult.Success)
            val book = (result as SourceResult.Success).data.single()
            assertEquals(bookPath.removePrefix("/"), book.id)
            assertEquals("Synthetic Kotlin Book", book.title)
            assertEquals(listOf("/s/Kotlin"), requests)
        } finally {
            ManagedSourceCatalogRegistry.install(previous ?: ManagedSourceCatalog(emptyList()))
        }
    }

    @Test
    @Category(ExternalZLibrary::class)
    fun testZLibrarySourceUnauthenticatedDownloadRequiresLogin() = runTest {
        val zlibSource = ZLibrarySource(context, credentialStorage)
        zlibSource.logout()
        val result = zlibSource.getDownloadInfo("12345")
        assertTrue(result is com.example.source.SourceResult.Error)
        val err = (result as com.example.source.SourceResult.Error).exception
        assertEquals(com.example.source.SourceException.LoginRequired, err)
    }
}
