package com.example.source.impl

import java.io.IOException
import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import javax.net.ssl.SSLException

internal enum class PixivNetworkFailure {
    DNS, TLS, TIMEOUT, UNREACHABLE, OTHER
}

/** Classify ordinary transport failures without changing the route or TLS validation. */
internal fun classifyPixivNetworkFailure(error: IOException): PixivNetworkFailure {
    val causes = generateSequence<Throwable>(error) { it.cause }.take(8).toList()
    return when {
        causes.any { it is SSLException } -> PixivNetworkFailure.TLS
        causes.any { it is UnknownHostException } -> PixivNetworkFailure.DNS
        causes.any { it is SocketTimeoutException } -> PixivNetworkFailure.TIMEOUT
        causes.any { it is ConnectException || it is NoRouteToHostException } -> PixivNetworkFailure.UNREACHABLE
        else -> PixivNetworkFailure.OTHER
    }
}
