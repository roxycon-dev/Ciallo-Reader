package com.example.data.listening

import org.junit.Assert.*
import org.junit.Test

import java.net.SocketTimeoutException

class SpeechRetryPolicyTest {
    @Test fun classifiesStatusAndTransportFailures() {
        val expected = mapOf(401 to FailureKind.Auth, 403 to FailureKind.Auth, 404 to FailureKind.Http4xxFatal,
            429 to FailureKind.Http429, 500 to FailureKind.Http5xx)
        expected.forEach { (code, kind) -> assertEquals(kind, classify(SpeechHttpException(code))) }
        assertEquals(FailureKind.Timeout, classify(SocketTimeoutException()))
        assertEquals(FailureKind.Network, classify(java.net.UnknownHostException()))
        assertEquals(FailureKind.Protocol, classify(java.net.ProtocolException()))
        assertEquals(FailureKind.BadAudio, classify(BadAudioException()))
    }

    @Test fun jitterAndServerDelayStayWithinTheRetryBudget() {
        listOf(400L, 1200L, 3000L).forEachIndexed { attempt, base ->
            assertEquals(base * 8 / 10, retryDelayMs(FailureKind.Network, attempt, 0.0))
            assertEquals(base, retryDelayMs(FailureKind.Unknown, attempt, .5))
            assertTrue(retryDelayMs(FailureKind.Http5xx, attempt, 1.0)!! in base * 12 / 10..base * 12 / 10 + 1)
        }
        assertEquals(3_000L, retryDelayMs(SpeechHttpException(429, 3), 0, 0.0))
        assertEquals(8_000L, retryDelayMs(SpeechHttpException(429, 120), 2, 0.0))
        assertNull(retryDelayMs(SpeechHttpException(429, 10), 3, 0.0))
        for (kind in listOf(FailureKind.Protocol, FailureKind.Auth, FailureKind.BadAudio, FailureKind.Http4xxFatal)) {
            assertNull(retryDelayMs(kind, 0, .5))
        }
    }
}
