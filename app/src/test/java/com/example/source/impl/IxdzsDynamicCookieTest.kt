package com.example.source.impl

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.source.SourceResult
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** 2026-12 爱下电子书把 __cn_v 门从固定值改成按出口 IP 动态计算；书源需从挑战页脚本推导并重试。 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class IxdzsDynamicCookieTest {
    private val context get() = ApplicationProvider.getApplicationContext<Context>()
    private val challenge = """<!DOCTYPE html><html><head><title>Loading...</title></head><body><script>(function(){if(navigator.webdriver){document.body.innerHTML="Access denied.";return;}var d=new Date();d.setTime(d.getTime()+86400000);var s=(1449873).toString(36)+(1195).toString(36);document.cookie="__cn_v=66.90.98.37"+"_"+s+"; expires="+d.toUTCString()+"; path=/; SameSite=Lax";if(document.cookie.indexOf("__cn_v=")!==-1){location.reload();}else{document.body.innerHTML="Please enable Cookies and refresh.";}})();</script></body></html>"""
    private val chapterHtml = """<!doctype html><html><head><title>第134章 测试章节</title></head><body><article class="page-content"><section><p>书接上回，这是用于验证动态 Cookie 门之后的完整正文第一段。</p><p>第二段正文同样需要足够长度，确认解析器提取的是正文而不是挑战页。</p></section></article></body></html>"""

    @Test
    fun derivesChallengeCookieAndRetriesChapterPage() = runBlocking {
        val cookiesSeen = mutableListOf<String>()
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            val cookie = request.header("Cookie").orEmpty()
            cookiesSeen += cookie
            val body = if (cookie.contains("__cn_v=66.90.98.37_v2q9x7")) chapterHtml else challenge
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                .body(body.toResponseBody()).build()
        }.build()
        val source = IxdzsSource(context, client = client)
        val result = source.getChapterText("624710/p134")
        assertTrue("expected success, got $result", result is SourceResult.Success)
        val text = (result as SourceResult.Success).data
        assertTrue(text.contains("完整正文第一段"))
        assertEquals(2, cookiesSeen.size)
        assertTrue(cookiesSeen[1].contains("__cn_v=66.90.98.37_v2q9x7"))
    }
}
