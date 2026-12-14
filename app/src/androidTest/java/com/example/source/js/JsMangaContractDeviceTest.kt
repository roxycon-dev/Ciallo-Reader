package com.example.source.js

import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.example.source.SourceException
import com.example.source.SourceResult
import java.lang.reflect.Proxy
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

/** No disk preferences, credentials or network. Only these original fixture classes execute. */
@RunWith(AndroidJUnit4::class)
class JsMangaContractDeviceTest {
    private class IsolatedContext : ContextWrapper(ApplicationProvider.getApplicationContext<Context>()) {
        @Volatile var signedIn = false
        @Volatile var unexpectedStorage = false
        private val editor = Proxy.newProxyInstance(javaClass.classLoader,
            arrayOf(SharedPreferences.Editor::class.java)) { proxy, method, args ->
            when (method.name) {
                "putBoolean" -> {
                    if (args?.get(0) == "logged_picacg") signedIn = args?.get(1) == true
                    else unexpectedStorage = true
                    proxy
                }
                "apply" -> null
                "commit" -> true
                else -> { unexpectedStorage = true; proxy }
            }
        } as SharedPreferences.Editor
        private val memory = Proxy.newProxyInstance(javaClass.classLoader,
            arrayOf(SharedPreferences::class.java)) { _, method, args ->
            when (method.name) {
                "getBoolean" -> if (args?.get(0) == "logged_picacg") signedIn else false
                "getString" -> {
                    if (args?.get(0) == "data_picacg_account") unexpectedStorage = true
                    null
                }
                "contains" -> false
                "getAll" -> emptyMap<String, Any>()
                "edit" -> editor
                else -> null
            }
        } as SharedPreferences
        override fun getApplicationContext(): Context = this
        override fun getSharedPreferences(name: String?, mode: Int): SharedPreferences = memory
    }

    private fun <T> value(result: SourceResult<T>): T = when (result) {
        is SourceResult.Success -> result.data
        is SourceResult.Error -> throw AssertionError(result.exception)
    }

    @Test fun importedCursorAndGroupedChaptersRetainPerChapterHeadersAndRejectBadRewrites() = runBlocking {
        val context = IsolatedContext()
        val script = """
            class Fixture extends ComicSource {
                key = 'fixture_cursor';
                name = 'Cursor';
                version = '1.0.0';
                search = {
                    optionList: [{default:['A','B']}, {options:['-id-最新']}],
                    async loadNext(keyword, options, cursor) {
                        if (this.key !== 'fixture_cursor' || cursor !== null ||
                            JSON.parse(options[0]).join(',') !== 'A,B' || options[1] !== '-id')
                            throw Error('bad cursor options or binding');
                        return {comics:[{id:71,title:keyword}]};
                    }
                };
                comic = {
                    loadInfo: async () => ({title:'Cursor', chapters:new Map([
                        ['Vol A', new Map([['a','First'],['b','Second']])],
                        ['Vol B', new Map([['c','Third']])]
                    ])}),
                    loadEp: async () => ({images:['https://raw.invalid/one', 'https://raw.invalid/two']}),
                    onImageLoad: (url,book,ep) => ({
                        url: ep === 'c' && url.endsWith('/two') ? 'file:///not-a-page' : url.replace('raw.', 'cdn.'),
                        headers: {Referer:'https://fixture.invalid/'+book+'/'+ep}
                    })
                };
            }
        """.trimIndent()
        val source = ImportedComicSources.inspectScript(context, script).source(context)
        val book = value(source.search("Cursor")).single()
        assertEquals("71", book.id)
        val rows = value(source.getChapters(book.id))
        assertEquals(listOf("Vol A", "Vol A", "Vol B"), rows.map { it.volume })
        val pageA = value(source.getChapterImages(rows[0].id))
        val pageB = value(source.getChapterImages(rows[1].id))
        assertEquals(listOf("https://cdn.invalid/one", "https://cdn.invalid/two"), pageA)
        assertEquals(pageA, pageB)
        for (index in listOf(1, 0, 1)) {
            val headers = source.getChapterImageHeaders(rows[index].id, pageA)
            for (url in pageA) {
                assertEquals("https://fixture.invalid/71/" + if (index == 0) "a" else "b", headers[url]?.get("Referer"))
                assertEquals(source.sourceKey, headers[url]?.get(ImportedComicSources.MEDIA_SCOPE_HEADER))
            }
        }
        val rejected = source.getChapterImages(rows[2].id)
        assertTrue(rejected is SourceResult.Error && rejected.exception is SourceException.ParseError)
        assertFalse(context.unexpectedStorage)
    }

    @Test fun picacgSyntheticSessionExpiryStopsNumericFallbackAndInvalidatesCachedChapters() = runBlocking {
        val context = IsolatedContext()
        val source = JsComicSource(context, "picacg", "Isolated fixture", "1", """
            class Fixture extends ComicSource {
                name = 'Isolated fixture';
                key = 'picacg';
                account = {reLogin: async () => { throw Error('unexpected account replay'); }};
                search = {
                    optionList:[{options:['dd-New to old']}],
                    load: async (keyword, options, page) => {
                        if (!this.isLogged || options[0] !== 'dd' || page !== 1) throw Error('invalid state');
                        if (keyword === '123') await this.account.reLogin();
                        return {comics:[{id:'demo',title:'Original fixture'}]};
                    }
                };
                comic = {
                    loadInfo: async id => ({title:id,chapters:{ep:'Chapter'}}),
                    loadEp: async () => ({images:['https://fixture.invalid/one']})
                };
            }
        """.trimIndent())
        assertEquals(SourceResult.Error(SourceException.LoginRequired), source.search("fixture"))
        context.signedIn = true
        val book = value(source.search("fixture")).single()
        val chapter = value(source.getChapters(book.id)).single()
        assertEquals(1, value(source.getChapterImages(chapter.id)).size)
        assertEquals(SourceResult.Error(SourceException.LoginRequired), source.search("123"))
        assertFalse(source.isLoggedIn())
        assertEquals(SourceResult.Error(SourceException.LoginRequired), source.getDetail(book.id))
        assertEquals(SourceResult.Error(SourceException.LoginRequired), source.getChapters(book.id))
        assertEquals(SourceResult.Error(SourceException.LoginRequired), source.getChapterImages(chapter.id))
        // Check the legacy account slot with an empty marker only. No user information or
        // credential of any kind is supplied to this bridge or backed by disk storage.
        val bridge = JsMessageHandler(context, "picacg")
        bridge.handle(mapOf("method" to "save_data", "data_key" to "account", "data" to emptyList<Any>()))
        assertNull(bridge.handle(mapOf("method" to "load_data", "data_key" to "account")))
        assertFalse(context.unexpectedStorage)
    }
}
