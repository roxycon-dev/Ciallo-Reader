package com.example.library

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class Wenku8BrowserFallbackTest {
    @Test fun `refused downloads can open the same official book page`() {
        for (error in listOf("源站拒绝免登录下载（HTTP 401）", "源站拒绝免登录下载（HTTP 403）",
            "服务器返回了验证或错误页，下载链接可能已过期，请重新获取链接")) {
            assertEquals("https://wenku8.ywy.moe/books/2638", wenku8BrowserFallbackUrl("wenku8_library", "2638", error))
        }
    }

    @Test fun `other sources invalid IDs and file failures do not offer browser access`() {
        val denied = "源站拒绝免登录下载（HTTP 403）"
        assertNull(wenku8BrowserFallbackUrl("alicesw", "2638", denied))
        assertNull(wenku8BrowserFallbackUrl("wenku8_library", "../2638", denied))
        assertNull(wenku8BrowserFallbackUrl("wenku8_library", "2638", "EPUB 文件校验失败"))
    }
}
