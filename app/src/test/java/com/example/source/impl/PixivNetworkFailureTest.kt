package com.example.source.impl

import java.io.IOException
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import javax.net.ssl.SSLHandshakeException
import org.junit.Assert.assertEquals
import org.junit.Test

class PixivNetworkFailureTest {
    @Test fun dnsFailureIsNotReportedAsAnHttpResponse() {
        assertEquals(PixivNetworkFailure.DNS, classifyPixivNetworkFailure(UnknownHostException()))
    }

    @Test fun nestedHandshakeErrorRetainsTlsCategory() {
        val error = IOException("wrapper", SSLHandshakeException("synthetic"))
        assertEquals(PixivNetworkFailure.TLS, classifyPixivNetworkFailure(error))
    }

    @Test fun timeoutAndUnreachableAreDistinct() {
        assertEquals(PixivNetworkFailure.TIMEOUT, classifyPixivNetworkFailure(SocketTimeoutException()))
        assertEquals(PixivNetworkFailure.UNREACHABLE, classifyPixivNetworkFailure(ConnectException()))
    }

    @Test fun unrelatedFailuresKeepTheGenericMessageCategory() {
        assertEquals(PixivNetworkFailure.OTHER, classifyPixivNetworkFailure(IOException("synthetic")))
    }
}
