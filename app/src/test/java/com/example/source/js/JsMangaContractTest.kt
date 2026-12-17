package com.example.source.js

import android.app.Application
import android.content.Context
import android.content.ContextWrapper
import android.content.res.AssetManager
import androidx.test.core.app.ApplicationProvider
import com.example.source.SourceException
import com.example.source.SourceResult
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class JsMangaContractTest {
    private val app: Context get() = ApplicationProvider.getApplicationContext()

    @Test fun requiredLoginStopsSearchNumberFallbackAndOpeningBeforeNativeBootstrap() = runBlocking {
        val noRuntime = object : ContextWrapper(app) {
            override fun getAssets(): AssetManager = error("Signed-out actions must not touch JS assets")
        }
        val source = JsComicSource(noRuntime, "picacg", "Account fixture", "1", "throw Error('unexpected')")
        assertTrue(source.capabilities.searchRequiresLogin)
        assertTrue(source.capabilities.downloadRequiresLogin)
        val attempts = listOf(source.search("fixture"), source.search("#123"), source.getChapters("comic"),
            source.getDetail("comic"), source.getDiscoverMetadata("comic"), source.getChapterImages("comic\u00011"))
        for (result in attempts) assertSame(SourceException.LoginRequired, (result as SourceResult.Error).exception)
        assertEquals(emptySet<String>(), JsSourceRepo.healthCheck(listOf(source)))
    }

    @Test fun anOptionalLoginMustNotDisableVomicSearchOrImportedNoSearchDeclaration() = runBlocking {
        val vomic = JsComicSource(app, "vomic", "Fixture", "1", "unused")
        assertFalse(vomic.capabilities.searchRequiresLogin)
        assertTrue(vomic.capabilities.downloadRequiresLogin)
        val imported = JsComicSource(app, "import_" + "a".repeat(32), "Fixture", "1", "unused",
            importedClassName = "Fixture", importedAccount = true, importedSearch = false)
        assertTrue(imported.supportsImportedLogin)
        assertFalse(imported.capabilities.supportSearch)
        assertTrue(imported.search("fixture") is SourceResult.Error)
    }

    @Test fun refusalOrExpiryIsNotAnEmptySearchAndNeverEchoesTheResponse() {
        for (raw in listOf("HTTP 401", "Invalid Status Code 401", "Failed to reLogin: Invalid account data",
            "Not logged in", "Login expired", "请先登录", "请先在源管理登录 vomic 账号", "图片获取失败，请确认登录状态")) {
            assertTrue(raw, jsAccessDenied(raw))
            assertSame(raw, SourceException.LoginRequired, jsSourceFailure(raw))
        }
        for (code in listOf(403, 429, 451)) {
            val raw = "Invalid status code: $code body=DO_NOT_DISPLAY\n at service.js"
            val failure = jsSourceFailure(raw)
            assertTrue(jsAccessDenied(raw))
            assertTrue(failure is SourceException.NetworkError)
            assertTrue(failure.message.orEmpty().contains("HTTP $code"))
            assertFalse(failure.message.orEmpty().contains("DO_NOT_DISPLAY"))
            assertFalse(failure.message.orEmpty().contains("service.js"))
        }
        assertTrue(jsAccessDenied("源站返回验证或拦截页面，请稍后重试"))
        assertTrue(jsAccessDenied("该内容需要购买"))
        assertFalse(jsAccessDenied("无匹配作品 401"))
        assertFalse(jsAccessDenied("Connection reset"))
    }

    @Test fun siteDenialsOfferOnlyRealVerificationEntrypointsAndNoResponseContents() {
        for (source in listOf("mycomic", "bilimanga")) {
            val e = jsSourceFailure("HTTP 403 body=do_not_display", source)
            assertTrue(e is SourceException.NetworkError)
            assertTrue(e.message!!.contains("「验证」"))
            assertFalse(e.message!!.contains("do_not_display"))
            assertTrue(jsAccessDenied("原站需要浏览器验证"))
            assertTrue(jsSourceFailure("HTTP 429", source).message!!.contains("HTTP 429"))
        }
        val goda = jsSourceFailure("Invalid status code: 403", "goda")
        assertTrue(goda.message!!.contains("HTTP 403"))
        assertFalse(goda.message!!.contains("验证"))
        assertTrue(jsSourceFailure("19漫画两个站点线路均不可用：timeout", "nineteen") is SourceException.NetworkError)
        assertTrue(jsSourceFailure("扑飞接口暂时无法连接，请重试", "pufei") is SourceException.NetworkError)
        assertTrue(jsSourceFailure("19漫画两个站点线路均不可用：无效页面") is SourceException.ParseError)
        assertTrue(jsSourceFailure("爱漫画线路暂时不可用：网络连接失败") is SourceException.NetworkError)
        assertTrue(jsSourceFailure("19漫画站点访问受限，请在源站确认") is SourceException.NetworkError)
    }

    @Test fun galleryAndEpisodicSourcesHaveDifferentEmptyDirectorySemantics() {
        for (key in listOf("nhentai", "ehentai", "hitomi", "wnacg", "import_fixture"))
            assertFalse(key, JsSourcePayload.requiresCatalogue(key))
        for (key in listOf("copy_manga", "copy_manga_multi_accounts", "picacg", "jm", "manwaba",
            "goda", "manhuaren", "mxs", "mycomic", "comick", "hcomic", "hot_manga", "vomic",
            "nineteen", "xipi", "pufei", "aimanhua", "bilimanga"))
            assertTrue(key, JsSourcePayload.requiresCatalogue(key))
    }

    @Test fun importedManifestsRejectOneBadMiddlePageInsteadOfRenumbering() {
        val first = "https://fixture.invalid/1.png"
        val last = "https://fixture.invalid/3.png"
        fun manifest(middle: String) = JSONObject().put("images", JSONArray(listOf(first, middle, last)))
        for (url in listOf("file:///tmp/not-a-page", "https://localhost/private", "http://127.0.0.1/2",
            "content://fixture/2", "javascript:bad", "   ")) {
            assertThrows(SourceException.ParseError::class.java) { JsSourcePayload.pages(manifest(url), true) }
        }
        assertEquals(listOf(first, "https://fixture.invalid/2.png", last),
            JsSourcePayload.pages(manifest("//fixture.invalid/2.png"), true))
        assertEquals(listOf(first, first, last), JsSourcePayload.pages(manifest(first), true))
        assertThrows(SourceException.ParseError::class.java) { JsSourcePayload.pageUrl("//localhost/rewritten", true) }
    }

    @Test fun rewrittenUrlsAndHeadersStayScopedEvenWhenTheCdnPathIsShared() {
        val cache = JsChapterImageCache(2)
        val raw = "https://fixture.invalid/raw"
        val cdn = "https://cdn.invalid/shared"
        fun store(chapter: String, target: String = cdn) {
            cache.put(chapter, JsChapterImageCache.Config(raw, target, mapOf("Referer" to "https://fixture.invalid/$chapter")))
        }
        store("one")
        store("two")
        assertEquals("https://fixture.invalid/one", cache.resolved("one", cdn)?.headers?.get("Referer"))
        assertEquals("https://fixture.invalid/two", cache.original("two", raw)?.headers?.get("Referer"))
        store("one", cdn + "-new")
        assertNull(cache.resolved("one", cdn))
        assertNotNull(cache.resolved("one", cdn + "-new"))
        assertNotNull(cache.resolved("two", cdn))
        store("three")
        assertNull(cache.original("one", raw))
        assertNull(cache.resolved("one", cdn + "-new"))
        assertNotNull(cache.resolved("two", cdn))
        cache.clear()
        assertNull(cache.resolved("two", cdn))
        assertNull(cache.original("three", raw))
    }

    @Test fun aLazyGalleryResolutionCanBeInvalidatedUsingItsOriginalPage() {
        val cache = JsChapterImageCache()
        val page = "https://fixture.invalid/page"
        val image = "https://fixture.invalid/media"
        val entry = JsChapterImageCache.Config(page, image, mapOf("Referer" to page))
        cache.put("$page\u0001", entry)
        assertEquals(entry, cache.gallery(page))
        assertEquals(entry, cache.gallery(image))
        cache.remove("$page\u0001", page)
        assertNull(cache.gallery(page))
        assertNull(cache.gallery(image))
    }
}
