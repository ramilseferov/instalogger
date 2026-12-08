package com.instalogger.app.engine.network

import com.instalogger.app.util.AppLogger
import okhttp3.Authenticator
import okhttp3.ConnectionPool
import okhttp3.Credentials
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.Route
import java.io.IOException
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.ProxySelector
import java.net.SocketAddress
import java.net.URI
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit

/**
 * Central OkHttp / yt-dlp transport factory governed by [NetworkShieldManager].
 *
 * Every external HTTP client in InstaLogger is created through [builderFor] or [clientFor]
 * so mode switches, Tor NEWNYM circuit rotations, proxy failover, Kill-Switch fail-closed
 * blocking, and local-network bypasses apply dynamically across the entire app with zero
 * restart required.
 */
class NetworkTransportFactory(
    private val shieldManager: NetworkShieldManager
) {
    private val trackedPools = CopyOnWriteArrayList<ConnectionPool>()

    fun resolveRouteFor(
        category: TrafficCategory,
        hasAuthenticatedSession: Boolean = false
    ): EffectiveRoute {
        return shieldManager.resolveEffectiveRoute(category, hasAuthenticatedSession)
    }

    fun builderFor(
        category: TrafficCategory,
        connectTimeoutSeconds: Long = 15L,
        readTimeoutSeconds: Long = 20L,
        writeTimeoutSeconds: Long = 20L,
        followRedirects: Boolean = true,
        followSslRedirects: Boolean = followRedirects
    ): OkHttpClient.Builder {
        if (category == TrafficCategory.DIRECT_LOCAL) {
            return OkHttpClient.Builder()
                .connectTimeout(connectTimeoutSeconds, TimeUnit.SECONDS)
                .readTimeout(readTimeoutSeconds, TimeUnit.SECONDS)
                .writeTimeout(writeTimeoutSeconds, TimeUnit.SECONDS)
                .followRedirects(followRedirects)
                .followSslRedirects(followSslRedirects)
                .proxy(Proxy.NO_PROXY)
        }

        val pool = ConnectionPool(5, 90, TimeUnit.SECONDS)
        trackedPools.add(pool)

        // Request-scoped ThreadLocal tracks whether the current request carries an IG session cookie
        val activeRequestAuth = ThreadLocal<Boolean>()
        val routeSupplier: () -> EffectiveRoute = {
            val isAuth = activeRequestAuth.get() == true
            shieldManager.resolveEffectiveRoute(category, hasAuthenticatedSession = isAuth)
        }

        val dynamicProxySelector = object : ProxySelector() {
            override fun select(uri: URI?): List<Proxy> {
                val host = uri?.host
                if (LocalNetworkBypass.isLocalHost(host)) {
                    return listOf(Proxy.NO_PROXY)
                }
                return when (val route = routeSupplier()) {
                    is EffectiveRoute.Direct -> listOf(Proxy.NO_PROXY)
                    is EffectiveRoute.Blocked -> listOf(Proxy.NO_PROXY)
                    is EffectiveRoute.Tor -> listOf(Proxy.NO_PROXY) // Handled by Socks5hSocketFactory
                    is EffectiveRoute.Proxy -> {
                        if (route.node.protocol.isSocks) {
                            listOf(Proxy.NO_PROXY) // Handled by Socks5hSocketFactory
                        } else {
                            listOf(Proxy(Proxy.Type.HTTP, InetSocketAddress(route.node.host, route.node.port)))
                        }
                    }
                }
            }

            override fun connectFailed(uri: URI?, sa: SocketAddress?, ioe: IOException?) {
                val route = routeSupplier()
                if (route is EffectiveRoute.Proxy) {
                    shieldManager.reportProxyTransportError(route.node.id, ioe?.message ?: "Connection failed")
                }
            }
        }

        val dynamicProxyAuth = object : Authenticator {
            override fun authenticate(route: Route?, response: Response): Request? {
                if (response.request.header("Proxy-Authorization") != null) return null
                val effective = routeSupplier()
                if (effective is EffectiveRoute.Proxy && !effective.node.username.isNullOrBlank()) {
                    val cred = Credentials.basic(effective.node.username, effective.node.password.orEmpty())
                    return response.request.newBuilder()
                        .header("Proxy-Authorization", cred)
                        .build()
                }
                return null
            }
        }

        return OkHttpClient.Builder()
            .connectionPool(pool)
            .connectTimeout(connectTimeoutSeconds, TimeUnit.SECONDS)
            .readTimeout(readTimeoutSeconds, TimeUnit.SECONDS)
            .writeTimeout(writeTimeoutSeconds, TimeUnit.SECONDS)
            .followRedirects(followRedirects)
            .followSslRedirects(followSslRedirects)
            .dns(ShieldAwareDns(routeSupplier))
            .socketFactory(ShieldSocketFactory(routeSupplier))
            .proxySelector(dynamicProxySelector)
            .proxyAuthenticator(dynamicProxyAuth)
            .addInterceptor { chain ->
                val req = chain.request()
                val host = req.url.host
                if (LocalNetworkBypass.isLocalHost(host)) {
                    activeRequestAuth.set(false)
                    return@addInterceptor chain.proceed(req)
                }

                val cookieHeader = req.header("Cookie").orEmpty()
                val hasSessionCookie = cookieHeader.contains("sessionid=", ignoreCase = true)
                activeRequestAuth.set(hasSessionCookie)

                try {
                    val effective = shieldManager.resolveEffectiveRoute(category, hasAuthenticatedSession = hasSessionCookie)
                    if (effective is EffectiveRoute.Blocked) {
                        throw NetworkShieldBlockedException(effective.reason)
                    }
                    val resp = chain.proceed(req)
                    // Automatic RLE / 429 feedback into Smart Shield / Auto-Rotate
                    if (category == TrafficCategory.INSTAGRAM_API) {
                        val loc = resp.header("Location").orEmpty()
                        if (resp.code == 429 || (resp.code in 300..399 && loc.contains("is_from_rle", ignoreCase = true))) {
                            shieldManager.reportRateLimit("http_${resp.code}")
                        }
                    }
                    resp
                } catch (e: IOException) {
                    val effective = shieldManager.resolveEffectiveRoute(category, hasAuthenticatedSession = hasSessionCookie)
                    if (effective is EffectiveRoute.Proxy && e !is NetworkShieldBlockedException) {
                        shieldManager.reportProxyTransportError(effective.node.id, e.message ?: e.javaClass.simpleName)
                    }
                    throw e
                } finally {
                    activeRequestAuth.remove()
                }
            }
    }

    fun clientFor(
        category: TrafficCategory,
        connectTimeoutSeconds: Long = 15L,
        readTimeoutSeconds: Long = 20L,
        writeTimeoutSeconds: Long = 20L,
        followRedirects: Boolean = true,
        followSslRedirects: Boolean = followRedirects
    ): OkHttpClient {
        return builderFor(
            category = category,
            connectTimeoutSeconds = connectTimeoutSeconds,
            readTimeoutSeconds = readTimeoutSeconds,
            writeTimeoutSeconds = writeTimeoutSeconds,
            followRedirects = followRedirects,
            followSslRedirects = followSslRedirects
        ).build()
    }

    /**
     * Builds an ephemeral one-off OkHttpClient pinned to an explicit [EffectiveRoute]
     * for isolated proxy/route testing without disturbing global active pools.
     */
    fun clientForPinnedRoute(
        route: EffectiveRoute,
        timeoutSeconds: Long = 14L
    ): OkHttpClient {
        val routeSupplier = { route }
        val builder = OkHttpClient.Builder()
            .connectTimeout(timeoutSeconds, TimeUnit.SECONDS)
            .readTimeout(timeoutSeconds, TimeUnit.SECONDS)
            .writeTimeout(timeoutSeconds, TimeUnit.SECONDS)
            .dns(ShieldAwareDns(routeSupplier))
            .socketFactory(ShieldSocketFactory(routeSupplier))

        if (route is EffectiveRoute.Proxy && !route.node.protocol.isSocks) {
            builder.proxy(Proxy(Proxy.Type.HTTP, InetSocketAddress(route.node.host, route.node.port)))
            if (!route.node.username.isNullOrBlank()) {
                val cred = Credentials.basic(route.node.username, route.node.password.orEmpty())
                builder.proxyAuthenticator { _, response ->
                    if (response.request.header("Proxy-Authorization") != null) null
                    else response.request.newBuilder().header("Proxy-Authorization", cred).build()
                }
            }
        } else {
            builder.proxy(Proxy.NO_PROXY)
        }
        return builder.build()
    }

    /**
     * Resolves `--proxy` URI for embedded yt-dlp when [TrafficCategory.MEDIA_DOWNLOAD]
     * is routed through Network Shield. Throws [NetworkShieldBlockedException] if Kill-Switch blocks.
     */
    @Throws(NetworkShieldBlockedException::class)
    fun resolveYtDlpProxyUri(hasAuthenticatedSession: Boolean = false): String? {
        return when (val route = shieldManager.resolveEffectiveRoute(TrafficCategory.MEDIA_DOWNLOAD, hasAuthenticatedSession)) {
            is EffectiveRoute.Direct -> null
            is EffectiveRoute.Blocked -> throw NetworkShieldBlockedException(route.reason)
            is EffectiveRoute.Tor -> "socks5h://${route.host}:${route.port}"
            is EffectiveRoute.Proxy -> route.node.toRuntimeUri()
        }
    }

    fun evictAllConnections() {
        var count = 0
        for (pool in trackedPools) {
            runCatching {
                pool.evictAll()
                count++
            }
        }
        AppLogger.d(TAG, "Evicted $count OkHttp connection pool(s) after route update")
    }

    companion object {
        private const val TAG = "NetTransport"

        @Volatile
        var global: NetworkTransportFactory? = null
            internal set

        fun buildOrFallback(
            category: TrafficCategory,
            connectTimeoutSeconds: Long = 15L,
            readTimeoutSeconds: Long = 20L,
            writeTimeoutSeconds: Long = 20L,
            followRedirects: Boolean = true
        ): OkHttpClient.Builder {
            val factory = global
            if (factory != null) {
                return factory.builderFor(
                    category = category,
                    connectTimeoutSeconds = connectTimeoutSeconds,
                    readTimeoutSeconds = readTimeoutSeconds,
                    writeTimeoutSeconds = writeTimeoutSeconds,
                    followRedirects = followRedirects
                )
            }
            return OkHttpClient.Builder()
                .connectTimeout(connectTimeoutSeconds, TimeUnit.SECONDS)
                .readTimeout(readTimeoutSeconds, TimeUnit.SECONDS)
                .writeTimeout(writeTimeoutSeconds, TimeUnit.SECONDS)
                .followRedirects(followRedirects)
        }
    }
}
