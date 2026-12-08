package com.instalogger.app.engine.network

import com.instalogger.app.util.AppLogger
import okhttp3.ConnectionPool
import okhttp3.Credentials
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import java.io.IOException
import java.net.InetSocketAddress
import java.net.Proxy
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit

/**
 * Central OkHttp / yt-dlp transport factory governed by [NetworkShieldManager].
 *
 * Route Isolation Guarantee:
 * Direct / local / Sticky-Session authenticated requests use a strictly separate
 * [ConnectionPool] and direct OkHttp delegate, while Tor and Proxy routes each use
 * isolated per-route delegates and pools. An authenticated Direct socket can NEVER
 * be reused by an anonymous Tor/Proxy request (and vice versa), and Tor NEWNYM or
 * proxy rotations evict shielded pools immediately with zero app restart required.
 */
class NetworkTransportFactory(
    private val shieldManager: NetworkShieldManager
) {
    private val directPool = ConnectionPool(5, 90, TimeUnit.SECONDS)
    private val shieldClients = ConcurrentHashMap<String, OkHttpClient>()
    private val trackedShieldPools = CopyOnWriteArrayList<ConnectionPool>()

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
        followSslRedirects: Boolean = followRedirects,
        retryOnConnectionFailure: Boolean = true,
        requestInterceptor: Interceptor? = null
    ): OkHttpClient.Builder {
        if (category == TrafficCategory.DIRECT_LOCAL) {
            val directLocal = OkHttpClient.Builder()
                .connectionPool(directPool)
                .connectTimeout(connectTimeoutSeconds, TimeUnit.SECONDS)
                .readTimeout(readTimeoutSeconds, TimeUnit.SECONDS)
                .writeTimeout(writeTimeoutSeconds, TimeUnit.SECONDS)
                .followRedirects(followRedirects)
                .followSslRedirects(followSslRedirects)
                .retryOnConnectionFailure(retryOnConnectionFailure)
                .proxy(Proxy.NO_PROXY)
            if (requestInterceptor != null) {
                directLocal.addInterceptor(requestInterceptor)
            }
            return directLocal
        }

        val directDelegate = OkHttpClient.Builder()
            .connectionPool(directPool)
            .connectTimeout(connectTimeoutSeconds, TimeUnit.SECONDS)
            .readTimeout(readTimeoutSeconds, TimeUnit.SECONDS)
            .writeTimeout(writeTimeoutSeconds, TimeUnit.SECONDS)
            .followRedirects(followRedirects)
            .followSslRedirects(followSslRedirects)
            .retryOnConnectionFailure(retryOnConnectionFailure)
            .proxy(Proxy.NO_PROXY)
            .build()

        val outerBuilder = OkHttpClient.Builder()
            .connectTimeout(connectTimeoutSeconds, TimeUnit.SECONDS)
            .readTimeout(readTimeoutSeconds, TimeUnit.SECONDS)
            .writeTimeout(writeTimeoutSeconds, TimeUnit.SECONDS)
            .followRedirects(followRedirects)
            .followSslRedirects(followSslRedirects)
            .retryOnConnectionFailure(retryOnConnectionFailure)

        if (requestInterceptor != null) {
            outerBuilder.addInterceptor(requestInterceptor)
        }

        return outerBuilder.addInterceptor { chain ->
            if (chain.call().isCanceled()) {
                throw IOException("Canceled")
            }
            val req = chain.request()
            val host = req.url.host
            if (LocalNetworkBypass.isLocalHost(host)) {
                return@addInterceptor executeDelegated(directDelegate, req, chain)
            }

            val cookieHeader = req.header("Cookie").orEmpty()
            val hasSessionCookie = cookieHeader.contains("sessionid=", ignoreCase = true)
            val effective = shieldManager.resolveEffectiveRoute(
                category = category,
                hasAuthenticatedSession = hasSessionCookie
            )

            when (effective) {
                is EffectiveRoute.Blocked -> {
                    throw NetworkShieldBlockedException(effective.reason)
                }
                is EffectiveRoute.Direct -> {
                    val resp = executeDelegated(directDelegate, req, chain)
                    maybeReportRateLimit(category, resp.code, resp.header("Location"))
                    resp
                }
                is EffectiveRoute.Tor, is EffectiveRoute.Proxy -> {
                    val delegate = getOrCreateShieldDelegate(
                        route = effective,
                        connectTimeoutSeconds = connectTimeoutSeconds,
                        readTimeoutSeconds = readTimeoutSeconds,
                        writeTimeoutSeconds = writeTimeoutSeconds,
                        followRedirects = followRedirects,
                        followSslRedirects = followSslRedirects,
                        retryOnConnectionFailure = retryOnConnectionFailure
                    )
                    try {
                        val resp = executeDelegated(delegate, req, chain)
                        maybeReportRateLimit(category, resp.code, resp.header("Location"))
                        resp
                    } catch (e: IOException) {
                        if (effective is EffectiveRoute.Proxy && e !is NetworkShieldBlockedException) {
                            shieldManager.reportProxyTransportError(
                                effective.node.id,
                                e.message ?: e.javaClass.simpleName
                            )
                        }
                        throw e
                    }
                }
            }
        }
    }

    private fun executeDelegated(
        delegate: OkHttpClient,
        req: okhttp3.Request,
        chain: Interceptor.Chain
    ): okhttp3.Response {
        val subCall = delegate.newCall(req)
        return try {
            subCall.execute()
        } catch (e: IOException) {
            if (chain.call().isCanceled()) {
                subCall.cancel()
            }
            throw e
        }
    }

    private fun maybeReportRateLimit(category: TrafficCategory, code: Int, location: String?) {
        if (category != TrafficCategory.INSTAGRAM_API) return
        val loc = location.orEmpty()
        if (code == 429 || (code in 300..399 && loc.contains("is_from_rle", ignoreCase = true))) {
            shieldManager.reportRateLimit("http_$code")
        }
    }

    private fun getOrCreateShieldDelegate(
        route: EffectiveRoute,
        connectTimeoutSeconds: Long,
        readTimeoutSeconds: Long,
        writeTimeoutSeconds: Long,
        followRedirects: Boolean,
        followSslRedirects: Boolean,
        retryOnConnectionFailure: Boolean
    ): OkHttpClient {
        val routeKey = when (route) {
            is EffectiveRoute.Tor -> "tor:${route.host}:${route.port}"
            is EffectiveRoute.Proxy -> "proxy:${route.node.id}:${route.node.protocol.scheme}:${route.node.host}:${route.node.port}:${route.node.username.orEmpty().hashCode()}"
            else -> "direct"
        }
        val cacheKey = "$routeKey|$connectTimeoutSeconds|$readTimeoutSeconds|$writeTimeoutSeconds|$followRedirects|$followSslRedirects|$retryOnConnectionFailure"
        return shieldClients.computeIfAbsent(cacheKey) {
            val pool = ConnectionPool(5, 90, TimeUnit.SECONDS)
            trackedShieldPools.add(pool)
            buildPinnedClient(
                route = route,
                pool = pool,
                connectTimeoutSeconds = connectTimeoutSeconds,
                readTimeoutSeconds = readTimeoutSeconds,
                writeTimeoutSeconds = writeTimeoutSeconds,
                followRedirects = followRedirects,
                followSslRedirects = followSslRedirects,
                retryOnConnectionFailure = retryOnConnectionFailure
            )
        }
    }

    private fun buildPinnedClient(
        route: EffectiveRoute,
        pool: ConnectionPool,
        connectTimeoutSeconds: Long,
        readTimeoutSeconds: Long,
        writeTimeoutSeconds: Long,
        followRedirects: Boolean,
        followSslRedirects: Boolean,
        retryOnConnectionFailure: Boolean
    ): OkHttpClient {
        val routeSupplier = { route }
        val builder = OkHttpClient.Builder()
            .connectionPool(pool)
            .connectTimeout(connectTimeoutSeconds, TimeUnit.SECONDS)
            .readTimeout(readTimeoutSeconds, TimeUnit.SECONDS)
            .writeTimeout(writeTimeoutSeconds, TimeUnit.SECONDS)
            .followRedirects(followRedirects)
            .followSslRedirects(followSslRedirects)
            .retryOnConnectionFailure(retryOnConnectionFailure)
            .dns(ShieldAwareDns(routeSupplier))
            .socketFactory(ShieldSocketFactory(routeSupplier))

        if (route is EffectiveRoute.Proxy && !route.node.protocol.isSocks) {
            // createUnresolved prevents blocking local DNS lookup before OkHttp's ShieldAwareDns runs
            builder.proxy(
                Proxy(
                    Proxy.Type.HTTP,
                    InetSocketAddress.createUnresolved(route.node.host, route.node.port)
                )
            )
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

    fun clientFor(
        category: TrafficCategory,
        connectTimeoutSeconds: Long = 15L,
        readTimeoutSeconds: Long = 20L,
        writeTimeoutSeconds: Long = 20L,
        followRedirects: Boolean = true,
        followSslRedirects: Boolean = followRedirects,
        retryOnConnectionFailure: Boolean = true,
        requestInterceptor: Interceptor? = null
    ): OkHttpClient {
        return builderFor(
            category = category,
            connectTimeoutSeconds = connectTimeoutSeconds,
            readTimeoutSeconds = readTimeoutSeconds,
            writeTimeoutSeconds = writeTimeoutSeconds,
            followRedirects = followRedirects,
            followSslRedirects = followSslRedirects,
            retryOnConnectionFailure = retryOnConnectionFailure,
            requestInterceptor = requestInterceptor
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
        return buildPinnedClient(
            route = route,
            pool = ConnectionPool(0, 1, TimeUnit.SECONDS),
            connectTimeoutSeconds = timeoutSeconds,
            readTimeoutSeconds = timeoutSeconds,
            writeTimeoutSeconds = timeoutSeconds,
            followRedirects = true,
            followSslRedirects = true,
            retryOnConnectionFailure = false
        )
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
        val snapshot = trackedShieldPools.toList()
        trackedShieldPools.clear()
        shieldClients.clear()
        for (pool in snapshot) {
            runCatching {
                pool.evictAll()
                count++
            }
        }
        AppLogger.d(TAG, "Evicted $count shielded OkHttp connection pool(s) after route update")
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
            followRedirects: Boolean = true,
            followSslRedirects: Boolean = followRedirects,
            retryOnConnectionFailure: Boolean = true,
            requestInterceptor: Interceptor? = null
        ): OkHttpClient.Builder {
            val factory = global
            if (factory != null) {
                return factory.builderFor(
                    category = category,
                    connectTimeoutSeconds = connectTimeoutSeconds,
                    readTimeoutSeconds = readTimeoutSeconds,
                    writeTimeoutSeconds = writeTimeoutSeconds,
                    followRedirects = followRedirects,
                    followSslRedirects = followSslRedirects,
                    retryOnConnectionFailure = retryOnConnectionFailure,
                    requestInterceptor = requestInterceptor
                )
            }
            val fallback = OkHttpClient.Builder()
                .connectTimeout(connectTimeoutSeconds, TimeUnit.SECONDS)
                .readTimeout(readTimeoutSeconds, TimeUnit.SECONDS)
                .writeTimeout(writeTimeoutSeconds, TimeUnit.SECONDS)
                .followRedirects(followRedirects)
                .followSslRedirects(followSslRedirects)
                .retryOnConnectionFailure(retryOnConnectionFailure)
            if (requestInterceptor != null) {
                fallback.addInterceptor(requestInterceptor)
            }
            return fallback
        }
    }
}
