package com.example.source.network

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import javax.net.ssl.SSLHandshakeException

class NetworkErrorGuidanceTest {

    @Test
    fun unknownHostPointsReaderToDoh() {
        val text = NetworkErrorGuidance.message(UnknownHostException("example.com"))
        assertTrue(text.contains("DoH"))
        assertTrue(text.contains("网络工具箱"))
    }

    @Test
    fun timeoutSuggestsProxyModes() {
        val text = NetworkErrorGuidance.message(SocketTimeoutException("timeout"))
        assertTrue(text.contains("连接超时"))
        assertTrue(text.contains("代理模式"))
    }

    @Test
    fun certificateFailureSuggestsClockCheck() {
        val text = NetworkErrorGuidance.message(SSLHandshakeException("PKIX path building failed"))
        assertTrue(text.contains("证书"))
        assertTrue(text.contains("时间"))
    }

    @Test
    fun connectFailureSuggestsCheckingProxy() {
        val text = NetworkErrorGuidance.message(ConnectException("Failed to connect"))
        assertTrue(text.contains("无法连接"))
        assertTrue(text.contains("代理"))
    }

    @Test
    fun proxyAuthenticationMentions407() {
        assertTrue(NetworkErrorGuidance.proxyAuthentication().contains("407"))
    }

    @Test
    fun appendHintKeepsSourcePrefix() {
        val text = NetworkErrorGuidance.appendHint("爱丽丝书屋连接失败", SocketTimeoutException())
        assertTrue(text.startsWith("爱丽丝书屋连接失败"))
        assertTrue(text.contains("连接超时"))
    }

    @Test
    fun appendHintDoesNotDuplicateExistingHint() {
        val hint = NetworkErrorGuidance.message(UnknownHostException("example.com"))
        assertEquals(hint, NetworkErrorGuidance.appendHint(hint, UnknownHostException("example.com")))
    }

    @Test
    fun plainIoFailureIsLeftAlone() {
        assertNull(NetworkErrorGuidance.diagnose(IOException("boom")))
        assertEquals("boom", NetworkErrorGuidance.appendHint("boom", IOException("boom")))
    }

    @Test
    fun genericFallbackPointsToToolbox() {
        assertTrue(NetworkErrorGuidance.generic().contains("网络工具箱"))
    }
}
