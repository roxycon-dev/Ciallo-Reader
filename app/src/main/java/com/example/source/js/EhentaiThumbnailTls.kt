package com.example.source.js

import com.example.source.network.DirectRouteInterceptor
import okhttp3.ConnectionSpec
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import java.net.InetAddress
import java.net.Proxy
import java.net.Socket
import java.security.KeyStore
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory
import javax.net.ssl.TrustManagerFactory
import javax.net.ssl.X509TrustManager

internal object EhentaiThumbnailTls {
    fun isNoSniHost(host: String): Boolean = when (host.removeSuffix(".").lowercase()) {
        "ehgt.org", "www.ehgt.org" -> true
        else -> false
    }

    fun shouldUse(request: Request): Boolean =
        request.method == "GET" && request.url.isHttps && isNoSniHost(request.url.host) &&
            request.header(ImportedComicSources.MEDIA_SCOPE_HEADER) == null &&
            !DirectRouteInterceptor.shouldBypass()

    fun install(builder: OkHttpClient.Builder) {
        val base = builder.build()
        val direct by lazy { directClient(base) }
        builder.addInterceptor { chain ->
            val request = chain.request()
            if (shouldUse(request)) JsSourceProxy.executeTracked(direct.newCall(request), chain.call())
            else chain.proceed(request)
        }
    }

    internal fun directClient(base: OkHttpClient): OkHttpClient {
        val trust = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm()).apply {
            init(null as KeyStore?)
        }.trustManagers.filterIsInstance<X509TrustManager>().single()
        val context = SSLContext.getInstance("TLS").apply { init(null, arrayOf(trust), null) }
        return base.newBuilder()
            // Application interceptors already ran on the parent call. Keep network checks.
            .apply { interceptors().clear() }
            .dns(SourceDns.dns())
            .proxy(Proxy.NO_PROXY)
            .followRedirects(false)
            .sslSocketFactory(ThumbnailSocketFactory(context.socketFactory), trust)
            .hostnameVerifier(OkHttpClient().hostnameVerifier)
            // OkHttp's Android TLS adapter can set the hostname again after createSocket.
            .connectionSpecs(base.connectionSpecs.filter { it.isTls }.map {
                ConnectionSpec.Builder(it).supportsTlsExtensions(false).build()
            })
            .protocols(listOf(Protocol.HTTP_1_1))
            .build()
    }

    private class ThumbnailSocketFactory(private val delegate: SSLSocketFactory) : SSLSocketFactory() {
        override fun getDefaultCipherSuites() = delegate.defaultCipherSuites
        override fun getSupportedCipherSuites() = delegate.supportedCipherSuites
        override fun createSocket(): Socket = delegate.createSocket()
        override fun createSocket(address: InetAddress, port: Int): Socket = delegate.createSocket(address, port)
        override fun createSocket(address: InetAddress, port: Int, local: InetAddress?, localPort: Int): Socket =
            delegate.createSocket(address, port, local, localPort)
        override fun createSocket(host: String, port: Int): Socket =
            delegate.createSocket(host, port).apply { if (isNoSniHost(host)) suppressSni() }
        override fun createSocket(host: String, port: Int, local: InetAddress?, localPort: Int): Socket =
            delegate.createSocket(host, port, local, localPort).apply { if (isNoSniHost(host)) suppressSni() }

        override fun createSocket(s: Socket, host: String, port: Int, autoClose: Boolean): Socket {
            if (!isNoSniHost(host)) return delegate.createSocket(s, host, port, autoClose)
            // Conscrypt can ignore empty serverNames and restrict reflective access. Give it
            // only the connected IP. OkHttp still checks the SAN against the original URL host.
            return delegate.createSocket(s, s.inetAddress.hostAddress, port, autoClose).apply { suppressSni() }
        }

        private fun Socket.suppressSni() {
            val socket = this as SSLSocket
            runCatching { javaClass.getMethod("setHostname", String::class.java).invoke(socket, null) }
            runCatching { javaClass.getMethod("setUseSessionTickets", Boolean::class.javaPrimitiveType).invoke(socket, true) }
            socket.sslParameters = socket.sslParameters.apply { serverNames = emptyList() }
        }
    }
}
