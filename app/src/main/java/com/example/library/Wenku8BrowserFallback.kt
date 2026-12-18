package com.example.library

internal fun wenku8BrowserFallbackUrl(sourceId: String, bookId: String, error: String): String? {
    if (sourceId != "wenku8_library" || !bookId.matches(Regex("[1-9][0-9]{0,8}"))) return null
    val sourceRefused = error.contains("（HTTP 401）") || error.contains("（HTTP 403）") ||
        error.startsWith("服务器返回了验证或错误页")
    return if (sourceRefused) "https://wenku8.ywy.moe/books/$bookId" else null
}
