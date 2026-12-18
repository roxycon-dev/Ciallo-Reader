package com.example.source.js

import com.example.source.SourceException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class JsMethodNotAllowedContextTest {
    @Test fun refusalOffersAnotherSectionOnlyForTheDiscoverFeed() {
        val raw = "Error: Invalid status code: 405, body: HTTP 403 login required opaque-fixture"
        val discovery = jsSourceFailure(raw, "manwaba", isDiscoverFeed = true)
        val otherOperation = jsSourceFailure(raw, "manwaba")

        assertTrue(discovery is SourceException.NetworkError)
        assertTrue(otherOperation is SourceException.NetworkError)
        assertEquals("源站接口不支持该请求（HTTP 405），请使用可用的其他发现栏目", discovery.message)
        assertEquals("源站接口不支持该请求（HTTP 405）", otherOperation.message)
        assertEquals(otherOperation.message, friendlyJsSourceError(raw))
    }

    @Test fun aggregateFormatterAlsoRedactsBodyFromExplicitHttpStatusFormat() {
        val raw = "HTTP 405 Method Not Allowed body=opaque-fixture"
        val formatted = friendlyJsSourceError(raw)
        assertEquals("源站接口不支持该请求（HTTP 405）", formatted)
        assertFalse(formatted.contains("opaque-fixture"))
    }
}
