package com.example.source.zlibrary

import android.content.Context
import com.example.library.ZLibraryNodeManager
import com.example.source.sync.ManagedNativeNovel
import com.example.source.sync.ManagedSourceCatalog
import com.example.source.sync.ManagedSourceCatalogRegistry
import com.example.source.sync.ManagedSourceEntry
import com.example.source.zlibrary.network.ZLibraryHttpClient
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.*
import java.util.Collections

/** Synthetic guest metadata and cookie-session fixtures; no outbound request is possible. */
internal class ZLibraryOfflineFixture(context: Context) {
    private val node = ZLibraryNodeManager.DEFAULT_NODE
    val bookPath = "/book/1234/deadbeef/synthetic-book"
    val requests = Collections.synchronizedList(mutableListOf<String>())
    private val previous = ManagedSourceCatalogRegistry.current()
    private val storage = ZLibraryCredentialStorage(
        context.getSharedPreferences("zlib-offline-fixture", Context.MODE_PRIVATE).also { it.edit().clear().commit() }
    )
    private val transport = OkHttpClient.Builder().addInterceptor { chain ->
        val request = chain.request()
        assertTrue(request.url.isHttps)
        assertNull(request.header("Cookie"))
        assertNull(request.header("Authorization"))
        val path = request.url.encodedPath
        requests += path
        val html = when {
            request.url.host == node && path.startsWith("/s/") ->
                """<z-bookcard href="$bookPath"><div slot="title">Synthetic Kotlin Book</div><div slot="author">Fixture Author</div></z-bookcard>"""
            request.url.host == "1lib.cz" && path == "/" -> "<html><body>Synthetic session</body></html>"
            else -> throw AssertionError("Unexpected fixture request: ${request.url}")
        }
        Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200).message("fixture")
            .body(html.toResponseBody("text/html; charset=utf-8".toMediaType())).build()
    }.build()
    val source = ZLibrarySource(context, storage,
        httpClient = ZLibraryHttpClient(storage, transportOverride = transport),
        managedMetadataClient = transport, managedSelectedNode = { node })
    init {
        val rule = ManagedNativeNovel.decode("zlibrary", mapOf("detailTitle" to "h1.book-title"))
        ManagedSourceCatalogRegistry.install(ManagedSourceCatalog(listOf(
            ManagedSourceEntry("zlibrary", "ebook", "Z-Library", null, null, nativeNovel = rule, scoped = true)
        )))
    }
    fun close() {
        storage.clear()
        ManagedSourceCatalogRegistry.install(previous ?: ManagedSourceCatalog(emptyList()))
    }
}
